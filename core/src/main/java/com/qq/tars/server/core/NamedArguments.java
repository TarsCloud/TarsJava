package com.qq.tars.server.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.tars.annotation.TarsHolder;
import com.qq.tars.protocol.tars.annotation.TarsMethodParameter;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.exc.ServerNoFuncException;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tup.UniAttribute;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Bridge named requests to the positional ABI of existing static dispatchers.
 * Keep the usual skeleton, filters, holder tags and generated method calls.
 */
final class NamedArguments {
    private static final Gson JSON = new GsonBuilder().create();
    private final Method method;
    private final short version;
    private final Charset charset;

    private NamedArguments(Method method, short version, Charset charset) {
        this.method = method;
        this.version = version;
        this.charset = charset;
    }

    static NamedArguments forRequest(Class<?> api, TarsServantRequest request, Charset charset) {
        short version = request.getVersion();
        if (version != TarsHelper.VERSION2 && version != TarsHelper.VERSION3 && version != TarsHelper.VERSIONJSON) {
            throw new TarsDecodeException("Unsupported request version " + version);
        }
        for (Method m : api.getMethods()) {
            if (m.getName().equals(request.getFunctionName()) && !m.isBridge()) {
                return new NamedArguments(m, version, charset);
            }
        }
        throw new ServerNoFuncException(TarsHelper.SERVERNOFUNCERR, "Unknown function " + request.getFunctionName());
    }

    private UniAttribute attributes() {
        UniAttribute attrs = new UniAttribute();
        attrs.setEncodeName(charset);
        if (version == TarsHelper.VERSION2) attrs.setNewDataNull();
        return attrs;
    }

    TarsInputStream decode(byte[] body) {
        TarsOutputStream os = new TarsOutputStream();
        os.setServerEncoding(charset);
        try {
            JsonObject json = null;
            UniAttribute attrs = attributes();
            if (version == TarsHelper.VERSIONJSON) {
                json = JSON.fromJson(new String(body, StandardCharsets.UTF_8), JsonObject.class);
                if (json == null) throw new IllegalArgumentException("Missing JSON object");
            } else if (version == TarsHelper.VERSION2) {
                attrs.decodeVersion2(body);
            } else {
                attrs.decodeVersion3(body);
            }
            int tag = 0;
            for (Parameter p : method.getParameters()) {
                tag++;
                if (p.isAnnotationPresent(TarsHolder.class)) continue;
                TarsMethodParameter input = p.getAnnotation(TarsMethodParameter.class);
                if (input == null) throw new IllegalArgumentException("Missing parameter metadata");
                String name = input.name();
                Type type = p.getParameterizedType();
                Object value = json == null ? attrs.getByClass(name, prototype(type))
                        : JSON.fromJson(json.get(name), type);
                if (value == null) throw new IllegalArgumentException("Missing argument " + name);
                os.write(value, tag);
            }
            return new TarsInputStream(os.toByteArray());
        } catch (Exception ex) {
            throw new TarsDecodeException("Invalid " + method.getName() + " request: " + ex.getMessage());
        } finally {
            os.getByteBuffer().release();
        }
    }

    byte[] encode(TarsBodyWriter writer) throws ReflectiveOperationException {
        TarsOutputStream os = new TarsOutputStream();
        os.setServerEncoding(charset);
        try {
            if (writer != null) writer.writeTo(os);
            TarsInputStream in = new TarsInputStream(os.toByteArray());
            in.setServerEncoding(charset);
            JsonObject json = version == TarsHelper.VERSIONJSON ? new JsonObject() : null;
            UniAttribute attrs = attributes();
            if (method.getReturnType() != void.class) {
                Object value = in.read(prototype(method.getGenericReturnType()), 0, true);
                if (json != null) json.add("tars_ret", JSON.toJsonTree(value));
                else attrs.put("", value);
            }
            int tag = 0;
            for (Parameter p : method.getParameters()) {
                tag++;
                TarsHolder out = p.getAnnotation(TarsHolder.class);
                if (out == null || !in.skipToTag(tag)) continue;
                Type type = ((ParameterizedType) p.getParameterizedType()).getActualTypeArguments()[0];
                Object value = in.read(prototype(type), tag, true);
                if (json != null) json.add(out.name(), JSON.toJsonTree(value));
                else attrs.put(out.name(), value);
            }
            return json != null ? JSON.toJson(json).getBytes(StandardCharsets.UTF_8) : attrs.encode();
        } finally {
            os.getByteBuffer().release();
        }
    }

    // TarsInputStream uses one sample element to decode generic containers.
    private static Object prototype(Type type) throws ReflectiveOperationException {
        if (type instanceof WildcardType w) return prototype(w.getUpperBounds()[0]);
        if (type instanceof ParameterizedType p) {
            Type[] args = p.getActualTypeArguments();
            if (p.getRawType() == List.class) return List.of(prototype(args[0]));
            if (p.getRawType() == Map.class) return Map.of(prototype(args[0]), prototype(args[1]));
        }
        if (type == boolean.class || type == Boolean.class) return false;
        if (type == byte.class || type == Byte.class) return (byte) 0;
        if (type == short.class || type == Short.class) return (short) 0;
        if (type == int.class || type == Integer.class) return 0;
        if (type == long.class || type == Long.class) return 0L;
        if (type == float.class || type == Float.class) return 0F;
        if (type == double.class || type == Double.class) return 0D;
        if (type == String.class) return "";
        if (type == byte[].class) return new byte[0];
        return ((Class<?>) type).getConstructor().newInstance();
    }
}
