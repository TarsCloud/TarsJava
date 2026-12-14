/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */

package rust

import (
	"fmt"
	"strings"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/ast"
)

// emitJsonHelperModule writes a compact, zero-dependency internal JSON codec
// module (`mod __tars_json`) so generated Rust code supports Tars JSON v5
// (`consts::JSON_VERSION = 5`) without requiring callers to add `serde` or
// `serde_json` to their Cargo.toml.
func (g *Generator) emitJsonHelperModule(sb *strings.Builder) {
	sb.WriteString(`mod __tars_json {
    use std::collections::HashMap;
    use tars_core::{Result, TarsError};

    pub fn escape_str(s: &str) -> String {
        let mut out = String::with_capacity(s.len() + 2);
        out.push('"');
        for ch in s.chars() {
            match ch {
                '"' => out.push_str("\\\""),
                '\\' => out.push_str("\\\\"),
                '\n' => out.push_str("\\n"),
                '\r' => out.push_str("\\r"),
                '\t' => out.push_str("\\t"),
                '\x08' => out.push_str("\\b"),
                '\x0c' => out.push_str("\\f"),
                c if (c as u32) < 0x20 => {
                    out.push_str(&format!("\\u{:04x}", c as u32));
                }
                c => out.push(c),
            }
        }
        out.push('"');
        out
    }

    pub fn fmt_f32(v: f32) -> String {
        if v.is_finite() { v.to_string() } else { "null".to_string() }
    }

    pub fn fmt_f64(v: f64) -> String {
        if v.is_finite() { v.to_string() } else { "null".to_string() }
    }

    fn skip_ws(bytes: &[u8], mut i: usize) -> usize {
        while i < bytes.len() && matches!(bytes[i], b' ' | b'\t' | b'\r' | b'\n') {
            i += 1;
        }
        i
    }

    fn parse_string_at(src: &str, start: usize) -> Result<(String, usize)> {
        let bytes = src.as_bytes();
        if start >= bytes.len() || bytes[start] != b'"' {
            return Err(TarsError::Codec("expected JSON string".into()));
        }
        let mut i = start + 1;
        let mut out = String::new();
        while i < bytes.len() {
            let b = bytes[i];
            if b == b'"' {
                return Ok((out, i + 1));
            }
            if b == b'\\' {
                i += 1;
                if i >= bytes.len() {
                    return Err(TarsError::Codec("unterminated JSON escape".into()));
                }
                match bytes[i] {
                    b'"' => { out.push('"'); i += 1; }
                    b'\\' => { out.push('\\'); i += 1; }
                    b'/' => { out.push('/'); i += 1; }
                    b'b' => { out.push('\x08'); i += 1; }
                    b'f' => { out.push('\x0c'); i += 1; }
                    b'n' => { out.push('\n'); i += 1; }
                    b'r' => { out.push('\r'); i += 1; }
                    b't' => { out.push('\t'); i += 1; }
                    b'u' => {
                        if i + 5 > bytes.len() {
                            return Err(TarsError::Codec("invalid JSON \\u escape".into()));
                        }
                        let hex = &src[i + 1..i + 5];
                        let code = u32::from_str_radix(hex, 16)
                            .map_err(|_| TarsError::Codec("invalid JSON \\u hex".into()))?;
                        if let Some(ch) = char::from_u32(code) {
                            out.push(ch);
                        }
                        i += 5;
                    }
                    other => {
                        out.push(other as char);
                        i += 1;
                    }
                }
            } else {
                let ch = src[i..].chars().next()
                    .ok_or_else(|| TarsError::Codec("invalid UTF-8 in JSON string".into()))?;
                out.push(ch);
                i += ch.len_utf8();
            }
        }
        Err(TarsError::Codec("unterminated JSON string".into()))
    }

    fn skip_value(src: &str, start: usize) -> Result<usize> {
        let bytes = src.as_bytes();
        let mut i = skip_ws(bytes, start);
        if i >= bytes.len() {
            return Err(TarsError::Codec("unexpected EOF in JSON".into()));
        }
        match bytes[i] {
            b'"' => {
                let (_, end) = parse_string_at(src, i)?;
                Ok(end)
            }
            b'{' => {
                i = skip_ws(bytes, i + 1);
                if i < bytes.len() && bytes[i] == b'}' {
                    return Ok(i + 1);
                }
                loop {
                    let (_, after_key) = parse_string_at(src, i)?;
                    i = skip_ws(bytes, after_key);
                    if i >= bytes.len() || bytes[i] != b':' {
                        return Err(TarsError::Codec("expected ':' in JSON object".into()));
                    }
                    i = skip_value(src, i + 1)?;
                    i = skip_ws(bytes, i);
                    if i >= bytes.len() {
                        return Err(TarsError::Codec("unterminated JSON object".into()));
                    }
                    if bytes[i] == b',' {
                        i = skip_ws(bytes, i + 1);
                        continue;
                    }
                    if bytes[i] == b'}' {
                        return Ok(i + 1);
                    }
                    return Err(TarsError::Codec("expected ',' or '}' in JSON object".into()));
                }
            }
            b'[' => {
                i = skip_ws(bytes, i + 1);
                if i < bytes.len() && bytes[i] == b']' {
                    return Ok(i + 1);
                }
                loop {
                    i = skip_value(src, i)?;
                    i = skip_ws(bytes, i);
                    if i >= bytes.len() {
                        return Err(TarsError::Codec("unterminated JSON array".into()));
                    }
                    if bytes[i] == b',' {
                        i = skip_ws(bytes, i + 1);
                        continue;
                    }
                    if bytes[i] == b']' {
                        return Ok(i + 1);
                    }
                    return Err(TarsError::Codec("expected ',' or ']' in JSON array".into()));
                }
            }
            _ => {
                while i < bytes.len() && !matches!(bytes[i], b',' | b'}' | b']' | b' ' | b'\t' | b'\r' | b'\n') {
                    i += 1;
                }
                Ok(i)
            }
        }
    }

    pub fn parse_object(src: &str) -> Result<HashMap<String, &str>> {
        let bytes = src.as_bytes();
        let mut i = skip_ws(bytes, 0);
        if i >= bytes.len() || bytes[i] != b'{' {
            return Err(TarsError::Codec("expected JSON object".into()));
        }
        i = skip_ws(bytes, i + 1);
        let mut map = HashMap::new();
        if i < bytes.len() && bytes[i] == b'}' {
            return Ok(map);
        }
        loop {
            let (key, after_key) = parse_string_at(src, i)?;
            i = skip_ws(bytes, after_key);
            if i >= bytes.len() || bytes[i] != b':' {
                return Err(TarsError::Codec("expected ':' in JSON object".into()));
            }
            let val_start = skip_ws(bytes, i + 1);
            let val_end = skip_value(src, val_start)?;
            map.insert(key, src[val_start..val_end].trim());
            i = skip_ws(bytes, val_end);
            if i >= bytes.len() {
                return Err(TarsError::Codec("unterminated JSON object".into()));
            }
            if bytes[i] == b',' {
                i = skip_ws(bytes, i + 1);
                continue;
            }
            if bytes[i] == b'}' {
                return Ok(map);
            }
            return Err(TarsError::Codec("expected ',' or '}' in JSON object".into()));
        }
    }

    pub fn parse_array(src: &str) -> Result<Vec<&str>> {
        let bytes = src.as_bytes();
        let mut i = skip_ws(bytes, 0);
        if i >= bytes.len() || bytes[i] != b'[' {
            return Err(TarsError::Codec("expected JSON array".into()));
        }
        i = skip_ws(bytes, i + 1);
        let mut items = Vec::new();
        if i < bytes.len() && bytes[i] == b']' {
            return Ok(items);
        }
        loop {
            let val_start = skip_ws(bytes, i);
            let val_end = skip_value(src, val_start)?;
            items.push(src[val_start..val_end].trim());
            i = skip_ws(bytes, val_end);
            if i >= bytes.len() {
                return Err(TarsError::Codec("unterminated JSON array".into()));
            }
            if bytes[i] == b',' {
                i = skip_ws(bytes, i + 1);
                continue;
            }
            if bytes[i] == b']' {
                return Ok(items);
            }
            return Err(TarsError::Codec("expected ',' or ']' in JSON array".into()));
        }
    }

    pub fn parse_str(src: &str) -> Result<String> {
        let trimmed = src.trim();
        let (s, _) = parse_string_at(trimmed, 0)?;
        Ok(s)
    }

    pub fn parse_bool(src: &str) -> Result<bool> {
        match src.trim() {
            "true" => Ok(true),
            "false" => Ok(false),
            other => Err(TarsError::Codec(format!("invalid JSON bool: {}", other))),
        }
    }

    pub fn parse_num<T: std::str::FromStr>(src: &str) -> Result<T> {
        src.trim()
            .parse::<T>()
            .map_err(|_| TarsError::Codec(format!("invalid JSON number: {}", src.trim())))
    }
}

`)
}

// jsonEncodeExpr returns a Rust expression of type `String` encoding `expr` (of AST type `t`)
// as JSON. `isRef` indicates whether `expr` is already a reference (`&T`) or owned value (`T`).
func (g *Generator) jsonEncodeExpr(expr string, t ast.Type, depth int) string {
	switch v := t.(type) {
	case *ast.BuiltinType:
		switch v.Kind {
		case ast.KindVoid:
			return "String::from(\"null\")"
		case ast.KindBool:
			return fmt.Sprintf("if %s { String::from(\"true\") } else { String::from(\"false\") }", expr)
		case ast.KindFloat:
			return fmt.Sprintf("__tars_json::fmt_f32(%s)", expr)
		case ast.KindDouble:
			return fmt.Sprintf("__tars_json::fmt_f64(%s)", expr)
		case ast.KindString:
			return fmt.Sprintf("__tars_json::escape_str((%s).as_str())", expr)
		default:
			return fmt.Sprintf("(%s).to_string()", expr)
		}
	case *ast.VectorType:
		itemVar := fmt.Sprintf("__je%d", depth)
		elemExpr := g.jsonEncodeExpr("*"+itemVar, v.ElementType, depth+1)
		if !g.isCopyType(v.ElementType) {
			elemExpr = g.jsonEncodeExpr(itemVar, v.ElementType, depth+1)
		}
		return fmt.Sprintf("{ let mut __s%d = String::from(\"[\"); for (__ji%d, %s) in (%s).iter().enumerate() { if __ji%d > 0 { __s%d.push(','); } __s%d.push_str(&(%s)); } __s%d.push(']'); __s%d }",
			depth, depth, itemVar, expr, depth, depth, depth, elemExpr, depth, depth)
	case *ast.MapType:
		kVar := fmt.Sprintf("__jk%d", depth)
		vVar := fmt.Sprintf("__jv%d", depth)
		keyStr := g.jsonMapKeyEncodeExpr(kVar, v.KeyType)
		valExpr := g.jsonEncodeExpr("*"+vVar, v.ValueType, depth+1)
		if !g.isCopyType(v.ValueType) {
			valExpr = g.jsonEncodeExpr(vVar, v.ValueType, depth+1)
		}
		return fmt.Sprintf("{ let mut __s%d = String::from(\"{\"); for (__ji%d, (%s, %s)) in (%s).iter().enumerate() { if __ji%d > 0 { __s%d.push(','); } __s%d.push_str(&__tars_json::escape_str(%s)); __s%d.push(':'); __s%d.push_str(&(%s)); } __s%d.push('}'); __s%d }",
			depth, depth, kVar, vVar, expr, depth, depth, depth, keyStr, depth, depth, valExpr, depth, depth)
	case *ast.CustomType:
		return fmt.Sprintf("(%s).__to_tars_json()", expr)
	default:
		return "String::from(\"null\")"
	}
}

func (g *Generator) jsonMapKeyEncodeExpr(kRef string, keyType ast.Type) string {
	switch v := keyType.(type) {
	case *ast.BuiltinType:
		if v.Kind == ast.KindString {
			return fmt.Sprintf("(%s).as_str()", kRef)
		}
		return fmt.Sprintf("&(*%s).to_string()", kRef)
	case *ast.CustomType:
		return fmt.Sprintf("&(%s).__to_tars_json()", kRef)
	default:
		return fmt.Sprintf("&format!(\"{:?}\", %s)", kRef)
	}
}

// jsonDecodeExpr returns a Rust expression of type `Result<T>` decoding a JSON slice `rawExpr: &str`.
func (g *Generator) jsonDecodeExpr(rawExpr string, t ast.Type, currentNs string, depth int) string {
	switch v := t.(type) {
	case *ast.BuiltinType:
		switch v.Kind {
		case ast.KindVoid:
			return "Ok(())"
		case ast.KindBool:
			return fmt.Sprintf("__tars_json::parse_bool(%s)", rawExpr)
		case ast.KindString:
			return fmt.Sprintf("__tars_json::parse_str(%s)", rawExpr)
		default:
			return fmt.Sprintf("__tars_json::parse_num::<%s>(%s)", g.toRustType(v, currentNs), rawExpr)
		}
	case *ast.VectorType:
		elemVar := fmt.Sprintf("__jr%d", depth)
		var elemDecode string
		if isAnyByte(v.ElementType) {
			elemDecode = fmt.Sprintf("__tars_json::parse_num::<i16>(%s).map(|__b| __b as u8)", elemVar)
		} else {
			elemDecode = g.jsonDecodeExpr(elemVar, v.ElementType, currentNs, depth+1)
		}
		if v.IsArray {
			elemRust := g.arrayElementRustType(v, currentNs)
			return fmt.Sprintf("{ let __items%d = __tars_json::parse_array(%s)?; if __items%d.len() > %d { return Err(TarsError::Codec(format!(\"array length {} exceeds fixed size %d\", __items%d.len()))); } let mut __arr%d: [%s; %d] = std::array::from_fn(|_| Default::default()); for (__idx%d, %s) in __items%d.into_iter().enumerate() { __arr%d[__idx%d] = %s?; } Ok::<_, TarsError>(__arr%d) }",
				depth, rawExpr, depth, v.ArraySize, v.ArraySize, depth, depth, elemRust, v.ArraySize, depth, elemVar, depth, depth, depth, elemDecode, depth)
		}
		elemRust := g.vectorElementRustType(v, currentNs)
		return fmt.Sprintf("{ let __items%d = __tars_json::parse_array(%s)?; let mut __vec%d: Vec<%s> = Vec::with_capacity(__items%d.len()); for %s in __items%d { __vec%d.push(%s?); } Ok::<_, TarsError>(__vec%d) }",
			depth, rawExpr, depth, elemRust, depth, elemVar, depth, depth, elemDecode, depth)
	case *ast.MapType:
		kVar := fmt.Sprintf("__jmk%d", depth)
		vVar := fmt.Sprintf("__jmv%d", depth)
		keyRust := g.toRustType(v.KeyType, currentNs)
		valRust := g.toRustType(v.ValueType, currentNs)
		keyDecode := g.jsonMapKeyDecodeExpr(kVar, v.KeyType, currentNs)
		valDecode := g.jsonDecodeExpr(vVar, v.ValueType, currentNs, depth+1)
		return fmt.Sprintf("{ let __obj%d = __tars_json::parse_object(%s)?; let mut __map%d: HashMap<%s, %s> = HashMap::with_capacity(__obj%d.len()); for (%s, %s) in __obj%d { __map%d.insert(%s?, %s?); } Ok::<_, TarsError>(__map%d) }",
			depth, rawExpr, depth, keyRust, valRust, depth, kVar, vVar, depth, depth, keyDecode, valDecode, depth)
	case *ast.CustomType:
		rustTy := g.toRustType(v, currentNs)
		return fmt.Sprintf("%s::__from_tars_json(%s)", rustTy, rawExpr)
	default:
		return "Ok(())"
	}
}

func (g *Generator) jsonMapKeyDecodeExpr(keyStrVar string, keyType ast.Type, currentNs string) string {
	switch v := keyType.(type) {
	case *ast.BuiltinType:
		if v.Kind == ast.KindString {
			return fmt.Sprintf("Ok::<_, TarsError>(%s)", keyStrVar)
		}
		if v.Kind == ast.KindBool {
			return fmt.Sprintf("__tars_json::parse_bool(&%s)", keyStrVar)
		}
		return fmt.Sprintf("__tars_json::parse_num::<%s>(&%s)", g.toRustType(v, currentNs), keyStrVar)
	case *ast.CustomType:
		rustTy := g.toRustType(v, currentNs)
		return fmt.Sprintf("%s::__from_tars_json(&%s)", rustTy, keyStrVar)
	default:
		return fmt.Sprintf("Ok::<_, TarsError>(%s)", keyStrVar)
	}
}

func (g *Generator) isCopyType(t ast.Type) bool {
	switch v := t.(type) {
	case *ast.BuiltinType:
		return v.Kind != ast.KindString
	default:
		return false
	}
}
