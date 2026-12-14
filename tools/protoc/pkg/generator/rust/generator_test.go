package rust

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/ast"
	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/parser"
)

func parseIDL(t *testing.T, idl string) *ast.Document {
	t.Helper()
	p := parser.NewParser(idl, "test.tars", nil)
	doc, err := p.ParseString(idl)
	if err != nil {
		t.Fatalf("failed to parse IDL: %v", err)
	}
	return doc
}

func assertContains(t *testing.T, haystack, needle string) {
	t.Helper()
	if !strings.Contains(haystack, needle) {
		t.Errorf("expected generated code to contain:\n%s\n\nactual output:\n%s", needle, haystack)
	}
}

func assertNotContains(t *testing.T, haystack, needle string) {
	t.Helper()
	if strings.Contains(haystack, needle) {
		t.Errorf("expected generated code NOT to contain:\n%s\n\nactual output:\n%s", needle, haystack)
	}
}

func TestSortFieldsByTag(t *testing.T) {
	idl := `
module SortTest {
    struct OutOfOrder {
        5 require string fifth;
        1 require int first;
        3 optional bool third = true;
        0 require long zero;
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	// Original AST field order must not be mutated.
	origTags := []int{5, 1, 3, 0}
	for i, want := range origTags {
		if got := doc.Namespaces[0].Structs[0].Fields[i].Tag; got != want {
			t.Fatalf("AST field %d tag mutated: got %d, want %d", i, got, want)
		}
	}

	// Verify write_to emits tags in ascending order: 0, 1, 3, 5.
	writeStart := strings.Index(code, "fn write_to(&self, buf: &mut Buffer)")
	readStart := strings.Index(code, "fn read_from(reader: &mut Reader)")
	if writeStart < 0 || readStart < 0 {
		t.Fatalf("missing write_to or read_from in:\n%s", code)
	}
	writeBody := code[writeStart:readStart]
	readBody := code[readStart:]

	w0 := strings.Index(writeBody, "self.zero.encode(buf, 0)?")
	w1 := strings.Index(writeBody, "self.first.encode(buf, 1)?")
	w3 := strings.Index(writeBody, "self.third.encode(buf, 3)?")
	w5 := strings.Index(writeBody, "self.fifth.encode(buf, 5)?")
	if !(w0 >= 0 && w0 < w1 && w1 < w3 && w3 < w5) {
		t.Errorf("write_to tags not in ascending order: w0=%d w1=%d w3=%d w5=%d\n%s", w0, w1, w3, w5, writeBody)
	}

	r0 := strings.Index(readBody, "reader.read_int64_into(&mut __out.zero, 0, true)?")
	r1 := strings.Index(readBody, "reader.read_int32_into(&mut __out.first, 1, true)?")
	r3 := strings.Index(readBody, "reader.read_bool_into(&mut __out.third, 3, false)?")
	r5 := strings.Index(readBody, "reader.read_string_into(&mut __out.fifth, 5, true)?")
	if !(r0 >= 0 && r0 < r1 && r1 < r3 && r3 < r5) {
		t.Errorf("read_from tags not in ascending order: r0=%d r1=%d r3=%d r5=%d\n%s", r0, r1, r3, r5, readBody)
	}
}

func TestDefaultValuesAndOptionalOmission(t *testing.T) {
	idl := `
module DefTest {
    const int DEF_PORT = 8080;
    const string DEF_SEP = "|";

    enum Mode {
        FAST = 0,
        SAFE = 2
    };

    struct Config {
        0 require int id;
        1 optional bool enabled = true;
        2 optional int retries = 3;
        3 optional long offset = -10;
        4 optional float ratio = 1.5;
        5 optional double threshold = 10;
        6 optional string sep = "|";
        7 optional string emptyNote = "";
        8 optional Mode mode = SAFE;
        9 optional vector<string> items;
        10 optional map<string, int> labels;
        11 optional int port = DEF_PORT;
        12 optional string constSep = DEF_SEP;
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	// Explicit impl Default with IDL defaults
	assertContains(t, code, "impl Default for Config")
	assertContains(t, code, "enabled: true,")
	assertContains(t, code, "retries: 3,")
	assertContains(t, code, "offset: -10,")
	assertContains(t, code, "ratio: 1.5,")
	assertContains(t, code, "threshold: 10.0,")
	assertContains(t, code, `sep: String::from("|"),`)
	assertContains(t, code, `empty_note: String::from(""),`)
	assertContains(t, code, "mode: Mode::SAFE,")
	assertContains(t, code, "port: DEF_PORT,")
	assertContains(t, code, "const_sep: String::from(DEF_SEP),")

	// Optional omission on write_to
	assertContains(t, code, "if self.enabled != true {")
	assertContains(t, code, "if self.retries != 3 {")
	assertContains(t, code, "if self.offset != -10 {")
	assertContains(t, code, "if self.ratio != 1.5 {")
	assertContains(t, code, "if self.threshold != 10.0 {")
	assertContains(t, code, `if self.sep != "|" {`)
	assertContains(t, code, "if !self.empty_note.is_empty() {")
	assertContains(t, code, "if !self.items.is_empty() {")
	assertContains(t, code, "if !self.labels.is_empty() {")
	assertContains(t, code, "if self.port != DEF_PORT {")
	assertContains(t, code, "if self.const_sep != DEF_SEP {")

	// read_*_into / decode_into on read_from preserves defaults
	assertContains(t, code, "reader.read_bool_into(&mut __out.enabled, 1, false)?;")
	assertContains(t, code, "reader.read_int32_into(&mut __out.retries, 2, false)?;")
	assertContains(t, code, "reader.read_int64_into(&mut __out.offset, 3, false)?;")
	assertContains(t, code, "reader.read_float_into(&mut __out.ratio, 4, false)?;")
	assertContains(t, code, "reader.read_double_into(&mut __out.threshold, 5, false)?;")
	assertContains(t, code, "reader.read_string_into(&mut __out.sep, 6, false)?;")
	assertContains(t, code, "__out.mode.decode_into(reader, 8, false)?;")
}

func TestUnsignedTypesAndByteVectors(t *testing.T) {
	idl := `
module BytesTest {
    struct Packet {
        0 require byte signedByte;
        1 require unsigned byte unsignedByte;
        2 require short signedShort;
        3 require unsigned short unsignedShort;
        4 require int signedInt;
        5 require unsigned int unsignedInt;
        6 require long signedLong;
        7 require vector<byte> rawBytes;
        8 optional vector<unsigned byte> unsignedBytes;
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, "pub signed_byte: i8,")
	assertContains(t, code, "pub unsigned_byte: u8,")
	assertContains(t, code, "pub signed_short: i16,")
	assertContains(t, code, "pub unsigned_short: u16,")
	assertContains(t, code, "pub signed_int: i32,")
	assertContains(t, code, "pub unsigned_int: u32,")
	assertContains(t, code, "pub signed_long: i64,")
	assertContains(t, code, "pub raw_bytes: Vec<u8>,")
	assertContains(t, code, "pub unsigned_bytes: Vec<u8>,")

	// Both vector<byte> and vector<unsigned byte> decode via read_bytes_into (SimpleList + List)
	assertContains(t, code, "reader.read_bytes_into(&mut __out.raw_bytes, 7, true)?;")
	assertContains(t, code, "reader.read_bytes_into(&mut __out.unsigned_bytes, 8, false)?;")

	// vector<byte> encodes as SimpleList via encode(); vector<unsigned byte> encodes as List of u8
	assertContains(t, code, "self.raw_bytes.encode(buf, 7)?;")
	assertContains(t, code, "buf.write_head(TarsType::List, 8)?;")

	// Also test direct AST construction with BuiltinType{KindByte, IsUnsigned: true}
	directDoc := &ast.Document{
		Namespaces: []*ast.Namespace{
			{
				Name: "Direct",
				Structs: []*ast.Struct{
					{
						Name: "DirectBytes",
						Fields: []*ast.Field{
							{
								Tag:        0,
								IsRequired: true,
								Name:       "ub",
								Type:       &ast.VectorType{ElementType: &ast.BuiltinType{Kind: ast.KindByte, IsUnsigned: true}},
							},
						},
					},
				},
			},
		},
	}
	directCode := gen.GenerateCode(directDoc)
	assertContains(t, directCode, "pub ub: Vec<u8>,")
	assertContains(t, directCode, "reader.read_bytes_into(&mut __out.ub, 0, true)?;")
}

func TestFixedSizeArrays(t *testing.T) {
	idl := `
module ArrayTest {
    struct Fixed {
        0 require int nums[4];
        1 optional byte raw[16];
        2 optional unsigned byte ubytes[8];
        3 optional string labels[40];
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, "pub nums: [i32; 4],")
	assertContains(t, code, "pub raw: [u8; 16],")
	assertContains(t, code, "pub ubytes: [u8; 8],")
	assertContains(t, code, "pub labels: [String; 40],")

	// Default uses std::array::from_fn (works for N > 32)
	assertContains(t, code, "labels: std::array::from_fn(|_| Default::default()),")

	// Encode: signed byte[16] writes SimpleList via write_bytes; others write List
	assertContains(t, code, "buf.write_bytes(&self.raw, 1)?;")
	assertContains(t, code, "buf.write_head(TarsType::List, 0)?;")

	// Decode: bounds check + read_bytes_into for byte arrays
	assertContains(t, code, "array length {} exceeds fixed size 4")
	assertContains(t, code, "array length {} exceeds fixed size 16")
	assertContains(t, code, "reader.read_bytes_into(&mut __bytes, 1, false)?")
	assertContains(t, code, "reader.read_bytes_into(&mut __bytes, 2, false)?")
}

func TestKeyStructHashAndEq(t *testing.T) {
	idl := `
module KeyTest {
    struct Record {
        0 require int id;
        1 require string name;
        2 optional double score;
        3 optional map<string, string> meta;
        4 optional float weight;
    };
    key[Record, id, name, weight];
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, "impl PartialEq for Record")
	assertContains(t, code, "self.id == other.id && self.name == other.name && self.weight.to_bits() == other.weight.to_bits()")
	assertContains(t, code, "impl Eq for Record {}")
	assertContains(t, code, "impl std::hash::Hash for Record")
	assertContains(t, code, "std::hash::Hash::hash(&self.id, state);")
	assertContains(t, code, "std::hash::Hash::hash(&self.name, state);")
	assertContains(t, code, "std::hash::Hash::hash(&self.weight.to_bits(), state);")
	// Non-key fields must not appear in PartialEq/Hash
	assertNotContains(t, code, "std::hash::Hash::hash(&self.meta")
}

func TestMultiNamespaceAndIncludes(t *testing.T) {
	idl := `
#include "shared_types.tars"
#include "dir/CommonDefs.tars"

module Common {
    struct Item {
        0 require int id;
    };
};

module Common {
    struct Extra {
        0 require Common::Item item;
    };
};

module Service {
    struct Wrapper {
        0 require Common::Item item;
        1 optional Shared::Badge badge;
    };
};
`
	doc := parseIDL(t, idl)
	outDir := t.TempDir()
	gen := NewGenerator(outDir)
	if err := gen.Generate(doc, "multi"); err != nil {
		t.Fatalf("Generate failed: %v", err)
	}

	raw, err := os.ReadFile(filepath.Join(outDir, "multi.rs"))
	if err != nil {
		t.Fatalf("failed to read multi.rs: %v", err)
	}
	code := string(raw)

	// Includes emitted cleanly
	assertContains(t, code, "use super::shared_types::*;")
	assertContains(t, code, "use super::common_defs::*;")

	// Both namespaces present in the same file (no overwrite!) and duplicate Common merged into one mod
	if strings.Count(code, "pub mod common {") != 1 {
		t.Errorf("expected exactly 1 merged `pub mod common {`, got %d", strings.Count(code, "pub mod common {"))
	}
	assertContains(t, code, "pub mod service {")
	assertContains(t, code, "pub struct Item")
	assertContains(t, code, "pub struct Extra")
	assertContains(t, code, "pub struct Wrapper")

	// Same-namespace reference uses bare type name; cross-namespace uses super::<ns>::<Type>
	assertContains(t, code, "pub item: Item,")
	assertContains(t, code, "pub item: super::common::Item,")
	assertContains(t, code, "pub badge: super::shared::Badge,")
}

func TestRustKeywordEscaping(t *testing.T) {
	idl := `
module match {
    struct KeywordHolder {
        0 require int type;
        1 require string match;
        2 require bool in;
        3 optional int ref;
        4 optional int mod;
        5 optional int fn;
        6 optional int impl;
        7 optional int loop;
        8 optional int move;
        9 optional int pub;
        10 optional int self;
        11 optional int super;
        12 optional int crate;
        13 optional int async;
        14 optional int await;
        15 optional int dyn;
        16 optional int where;
    };

    interface Svc {
        int match(int type, out string ref);
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, "pub mod r#match {")
	assertContains(t, code, "pub r#type: i32,")
	assertContains(t, code, "pub r#match: String,")
	assertContains(t, code, "pub r#in: bool,")
	assertContains(t, code, "pub r#ref: i32,")
	assertContains(t, code, "pub r#mod: i32,")
	assertContains(t, code, "pub r#fn: i32,")
	assertContains(t, code, "pub r#impl: i32,")
	assertContains(t, code, "pub r#loop: i32,")
	assertContains(t, code, "pub r#move: i32,")
	assertContains(t, code, "pub r#pub: i32,")
	assertContains(t, code, "pub r#async: i32,")
	assertContains(t, code, "pub r#await: i32,")
	assertContains(t, code, "pub r#dyn: i32,")
	assertContains(t, code, "pub r#where: i32,")

	// self, super, crate cannot be raw identifiers in Rust -> must use trailing underscore
	assertContains(t, code, "pub self_: i32,")
	assertContains(t, code, "pub super_: i32,")
	assertContains(t, code, "pub crate_: i32,")
	assertNotContains(t, code, "r#self")
	assertNotContains(t, code, "r#super")
	assertNotContains(t, code, "r#crate")

	// Derived identifiers must not contain invalid `r#` mid-identifier
	assertContains(t, code, "async fn r#match(&self, ctx: &Context, r#type: i32)")
	assertContains(t, code, "pub async fn match_with_context(")
	assertContains(t, code, "pub async fn match_oneway(")
	assertNotContains(t, code, "__out_r#")
	assertNotContains(t, code, "__default_out_r#")
}

func TestEnumUnknownValuesAndAliases(t *testing.T) {
	idl := `
module EnumTest {
    enum ErrCode {
        OK = 0,
        SUCCESS = 0,
        ERR = 1,
        FAIL = ERR,
        NEG = -5
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, "#[repr(transparent)]")
	assertContains(t, code, "pub struct ErrCode(pub i32);")
	assertContains(t, code, "pub const OK: Self = Self(0);")
	assertContains(t, code, "pub const SUCCESS: Self = Self(0);")
	assertContains(t, code, "pub const ERR: Self = Self(1);")
	assertContains(t, code, "pub const FAIL: Self = Self(1);")
	assertContains(t, code, "pub const NEG: Self = Self(-5);")

	// Must NOT collapse unknown i32 values to Members[0]
	assertContains(t, code, "impl From<i32> for ErrCode {\n        fn from(value: i32) -> Self {\n            Self(value)\n        }\n    }")
	assertContains(t, code, "impl From<ErrCode> for i32")
	assertNotContains(t, code, "_ => ErrCode::OK")
}

func TestServerDispatchAndProtocolInterop(t *testing.T) {
	idl := `
module RpcTest {
    interface Echo {
        string echo(string msg, out int count);
        void ping();
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	// tars_ping intercept
	assertContains(t, code, `if __req.s_func_name == "tars_ping"`)
	// Zero-copy framed decode & owned inline poll hook
	assertContains(t, code, "RequestPacket::decode_framed_bytes(pkg)")
	assertContains(t, code, "fn invoke_packet_owned(")
	// Queue timeout check
	assertContains(t, code, "if __expired {")
	assertContains(t, code, "consts::TARS_SERVER_QUEUE_TIMEOUT")
	// Bitflag checks for dyeing & trace
	assertContains(t, code, "__req.has_message_type(consts::TARS_MESSAGE_TYPE_DYED)")
	assertContains(t, code, "__req.has_message_type(consts::TARS_MESSAGE_TYPE_TRACE)")
	// Status & context propagation (lock-free & empty-skipping fast paths)
	assertContains(t, code, "ctx.set_req_status_mut(__req.status.clone());")
	assertContains(t, code, "ctx.set_req_context_mut(__req.context.clone());")
	assertContains(t, code, "ctx.merge_response_meta_mut(&mut __rsp.status, &mut __rsp.context);")
	// TUP v3 & JSON v5
	assertContains(t, code, "consts::TUP_VERSION => {")
	assertContains(t, code, "UniAttribute::decode(&mut __reader)?")
	assertContains(t, code, `__rsp_tup.put_buffer("", __ret_bytes.clone());`)
	assertContains(t, code, `__rsp_tup.put_buffer("tars_ret", __ret_bytes);`)
	assertContains(t, code, "consts::JSON_VERSION => {")
	assertContains(t, code, `__tars_json::parse_object(__json_str)?`)
	assertContains(t, code, `"\"tars_ret\":"`)
	// encode_auto (routes TUP to encode_tup, TARS/JSON to encode)
	assertContains(t, code, ".encode_auto().unwrap_or_default()")
	// Error code mapping via TarsError::error_code()
	assertContains(t, code, "__e.error_code()")
	// get_close_msg returns framed ResponsePacket::close_msg()
	assertContains(t, code, "ResponsePacket::close_msg().encode().unwrap_or_default()")
	// Server filters & shared dispatch support
	assertContains(t, code, "pub fn with_filters(mut self, filters: Arc<Filters>) -> Self")
	assertContains(t, code, "pub async fn dispatch(&self, ctx: &mut Context, __req: &RequestPacket) -> Result<ResponsePacket>")
	assertContains(t, code, "__filters.build_server_filter(Arc::clone(&__disp))")
}

func TestClientProxyEnhancements(t *testing.T) {
	idl := `
module ProxyTest {
    interface UserSvc {
        int query(routekey string userId, int limit, out vector<string> names);
        void notify(routekey long uid, string text);
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	// OneWay methods generated
	assertContains(t, code, "pub async fn query_oneway(&self, ctx: Context, user_id: String, limit: i32) -> Result<()>")
	assertContains(t, code, "pub async fn query_oneway_with_context(")
	assertContains(t, code, "pub async fn notify_oneway(&self, ctx: Context, uid: i64, text: String) -> Result<()>")
	assertContains(t, code, "self.proxy.invoke_oneway(")

	// Context/status-aware methods generated and write back response status/context
	assertContains(t, code, "pub async fn query_with_context(")
	assertContains(t, code, "ctx.set_res_status(__resp.status.clone());")
	assertContains(t, code, "ctx.set_res_context(__resp.context.clone());")
	assertContains(t, code, "*req_status = __resp.status;")
	assertContains(t, code, "*req_context = __resp.context;")

	// Out parameter encoded as default at its 1-based tag (tag 3) on client request
	assertContains(t, code, "let __default_out_names: Vec<String> = Default::default();")
	assertContains(t, code, "__buf.write_head(TarsType::List, 3)?;")

	// Route key automatic hash routing on Context
	assertContains(t, code, "fn __tars_route_hash_str(s: &str) -> u32")
	assertContains(t, code, "if !ctx.client_hash().is_hash {")
	assertContains(t, code, "let __route_hash: u32 = __tars_route_hash_str(&user_id);")
	assertContains(t, code, "let __route_hash: u32 = (uid as u64) as u32;")
	assertContains(t, code, "ctx.set_client_hash(0, __route_hash);")
}

func TestStringEscapesAndEmptyEnum(t *testing.T) {
	idl := `
module EdgeTest {
    const string GREETING = "hello \"tars\"\nline2";

    enum EmptyEnum {};

    struct WithEscapes {
        0 optional string msg = "a\"b\nc";
        1 optional EmptyEnum empty;
    };
};
`
	doc := parseIDL(t, idl)
	gen := NewGenerator(t.TempDir())
	code := gen.GenerateCode(doc)

	assertContains(t, code, `pub const GREETING: &str = "hello \"tars\"\nline2";`)
	assertContains(t, code, `msg: String::from("a\"b\nc"),`)
	assertContains(t, code, `if self.msg != "a\"b\nc" {`)
	assertContains(t, code, "impl Default for EmptyEnum {\n        fn default() -> Self {\n            Self(0)\n        }\n    }")
}

func TestExistingTarsFixtures(t *testing.T) {
	fixtures := []string{
		filepath.Join("..", "..", "..", "hello.tars"),
		filepath.Join("..", "..", "..", "test", "big.tars"),
		filepath.Join("..", "..", "..", "test", "example.tars"),
	}
	outDir := t.TempDir()
	gen := NewGenerator(outDir)

	for _, f := range fixtures {
		content, err := os.ReadFile(f)
		if err != nil {
			t.Fatalf("read fixture %s: %v", f, err)
		}
		p := parser.NewParser(string(content), f, []string{filepath.Dir(f)})
		doc, err := p.ParseString(string(content))
		if err != nil {
			t.Fatalf("parse fixture %s: %v", f, err)
		}
		base := strings.TrimSuffix(filepath.Base(f), filepath.Ext(f))
		if err := gen.Generate(doc, base); err != nil {
			t.Fatalf("generate fixture %s: %v", f, err)
		}
		outBytes, err := os.ReadFile(filepath.Join(outDir, base+".rs"))
		if err != nil {
			t.Fatalf("read generated %s.rs: %v", base, err)
		}
		if len(outBytes) == 0 {
			t.Fatalf("generated %s.rs is empty", base)
		}
	}
}
