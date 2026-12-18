import com.qq.tars.android.TarsClient;
import com.qq.tars.android.TarsRpcException;
import com.qq.tars.common.support.Holder;
import prx.InteropApp.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.Future;

public final class AndroidRpcSmoke {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) throws Exception {
        try (TarsClient client = new TarsClient(args[0], Integer.parseInt(args[1]),
                "InteropApp.InteropServer.InteropObj", 5000)) {
            InteropServicePrx proxy = new InteropServicePrx(client);
            client.ping();
            // Reuse this proxy for the whole burst; verify both the result and
            // the out parameter belong to the original caller.
            List<Future<Integer>> calls = new ArrayList<>();
            List<Holder<String>> details = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                Holder<String> out = new Holder<>();
                details.add(out);
                calls.add(proxy.async_returnErrorCode(i, "mux-" + i, out));
            }
            for (int i = calls.size() - 1; i >= 0; i--) {
                check(calls.get(i).get() == i && ("err:mux-" + i).equals(details.get(i).value),
                        "multiplexed response " + i);
            }
            System.out.println("ANDROID_MULTIPLEX_OK " + calls.size());
            Holder<Long> sum = new Holder<>();
            Holder<String> combined = new Holder<>();
            Holder<NestedItem> item = new Holder<>();
            Future<String> response = proxy.async_computeAndSplit(7, 9007199254740993L, "你好", sum,
                    combined, item, Collections.singletonMap("trace", "android"));
            check("你好=9007199254741000".equals(response.get()), "async return");
            check(sum.value == 9007199254741000L && "你好:9007199254741000".equals(combined.value)
                    && item.value.id == 7 && item.value.color == Color._COLOR_BLUE, "out parameters");

            ComplexPayload data = new ComplexPayload();
            data.iVal = -42;
            data.nested = item.value;
            data.strVal = "安卓";
            Holder<ComplexPayload> copy = new Holder<>();
            check(proxy.echoPayload(data, copy) == 0 && copy.value.nested.id == 7
                    && "安卓".equals(copy.value.strVal), "nested struct");
            Holder<Integer> opt = new Holder<>(), color = new Holder<>();
            Holder<String> text = new Holder<>();
            check(proxy.checkOptionalDefaults(data, opt, text, color) == -42 && opt.value == 42
                    && "tars-default".equals(text.value) && color.value == Color._COLOR_GREEN, "defaults");

            Holder<byte[]> bytes = new Holder<>();
            Holder<int[]> nums = new Holder<>();
            Holder<String[]> words = new Holder<>();
            Holder<Map<String, String>> kv = new Holder<>();
            Holder<Map<Integer, NestedItem>> items = new Holder<>();
            int count = proxy.echoContainers(item.value.payload, new int[]{0, -2}, new String[]{"a", "中文"},
                    Collections.singletonMap("hello", "world"), Collections.singletonMap(1, item.value),
                    bytes, nums, words, kv, items);
            check(count == 11 && Arrays.equals(bytes.value, item.value.payload) && nums.value[1] == -2
                    && words.value[1].equals("中文") && kv.value.get("hello").equals("world")
                    && items.value.get(1).id == 7, "containers");

            Holder<String> detail = new Holder<>();
            check(proxy.returnErrorCode(-5, "test", detail) == -5 && "err:test".equals(detail.value), "IDL return");
            try {
                client.invokeSync("noSuchFunction", null, null, null);
                throw new AssertionError("missing remote error");
            } catch (TarsRpcException expected) {
                check(expected.getServerCode() != 0, "remote error");
            }
            int before = proxy.getOnewayCount();
            proxy.oneway_notifyOneway(1, "oneway").get();
            for (int i = 0; i < 50 && proxy.getOnewayCount() == before; i++) Thread.sleep(20);
            check(proxy.getOnewayCount() == before + 1, "oneway");
            System.out.println("ANDROID_RPC_OK");
        }
    }
}
