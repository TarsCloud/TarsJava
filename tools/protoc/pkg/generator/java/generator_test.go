package java

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/parser"
)

func TestGenerateJavaAllModesAndTypes(t *testing.T) {
	idl := `
module DemoApp
{
	enum Status
	{
		OK = 0,
		ERROR = 1
	};

	const int MAX_COUNT = 100;
	const long BIG_NUM = 9999999999;
	const string TAG = "hello";

	struct Nested
	{
		0 require unsigned byte ubyteVal = 1;
		1 require unsigned short ushortVal = 2;
		2 require unsigned int uintVal = 3;
		3 optional bool isActive = true;
		4 optional bool flag = false;
	};

	struct Payload
	{
		0 require int id;
		1 optional string name = "default";
		2 optional Status status = OK;
		3 optional vector<byte> raw;
		4 optional map<string, vector<Nested>> nestedMap;
		5 optional map<String, String> legacyMap;
	};

	key[Payload, id, name];

	interface DemoService
	{
		int echo(Payload req, out Payload rsp);
		void notify(routekey int routeId, string msg);
	};
};
`
	p := parser.NewParser(idl, "demo.tars", nil)
	doc, err := p.ParseString(idl)
	if err != nil {
		t.Fatalf("parse failed: %v", err)
	}

	// Test client mode with package prefix
	clientDir := t.TempDir()
	gen := NewGenerator(clientDir)
	gen.SetPackagePrefix("com.qq.tars.test.")
	if err := gen.SetMode(ModeClient); err != nil {
		t.Fatalf("SetMode failed: %v", err)
	}
	if err := gen.Generate(doc, "demo"); err != nil {
		t.Fatalf("generate client failed: %v", err)
	}

	pkgDir := filepath.Join(clientDir, "com", "qq", "tars", "test", "demoapp")
	// Servant and ServantDispatcher must NOT be generated in client mode
	if _, err := os.Stat(filepath.Join(pkgDir, "DemoServiceServant.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServiceServant.java to not exist in client mode")
	}
	if _, err := os.Stat(filepath.Join(pkgDir, "DemoServiceServantDispatcher.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServiceServantDispatcher.java to not exist in client mode")
	}
	if _, err := os.Stat(filepath.Join(pkgDir, "DemoServicePrxProxy.java")); err != nil {
		t.Fatalf("expected DemoServicePrxProxy.java in client mode: %v", err)
	}

	payloadBytes, err := os.ReadFile(filepath.Join(pkgDir, "Payload.java"))
	if err != nil {
		t.Fatalf("read Payload.java: %v", err)
	}
	payloadCode := string(payloadBytes)
	mustContainPayload := []string{
		"package com.qq.tars.test.demoapp;",
		"public class Payload extends TarsStructBase implements Comparable<Payload>",
		"public TarsStructBase newInit()",
		"return new Payload();",
		"public int status = Status.OK.value();",
		"public byte[] raw = null;",
		"public java.util.Map<String, java.util.List<Nested>> nestedMap = null;",
		"public java.util.Map<String, String> legacyMap = null;",
		"cache_raw = new byte[1];",
		"this.name = _is.read(this.name, 1, false);",
		"this.legacyMap = _is.readStringMap(5, false);",
	}
	for _, want := range mustContainPayload {
		if !strings.Contains(payloadCode, want) {
			t.Errorf("Payload.java missing %q\n%s", want, payloadCode)
		}
	}
	if strings.Contains(payloadCode, "EncodingUtils") {
		t.Errorf("Payload.java must not reference non-existent EncodingUtils")
	}

	nestedBytes, err := os.ReadFile(filepath.Join(pkgDir, "Nested.java"))
	if err != nil {
		t.Fatalf("read Nested.java: %v", err)
	}
	nestedCode := string(nestedBytes)
	for _, want := range []string{
		"public class Nested extends TarsStructBase",
		"return new Nested();",
		"public short ubyteVal = (short)1;",
		"public int ushortVal = 2;",
		"public long uintVal = 3L;",
		"public boolean isActive()",
		"public void setActive(boolean isActive)",
		"public boolean isFlag()",
	} {
		if !strings.Contains(nestedCode, want) {
			t.Errorf("Nested.java missing %q\n%s", want, nestedCode)
		}
	}

	prxBytes, err := os.ReadFile(filepath.Join(pkgDir, "DemoServicePrx.java"))
	if err != nil {
		t.Fatalf("read DemoServicePrx.java: %v", err)
	}
	prxCode := string(prxBytes)
	for _, want := range []string{
		"@Servant",
		"public interface DemoServicePrx",
		"CompletableFuture<Integer> promise_echo(",
		"@TarsHolder(name=\"rsp\") Holder<Payload> rsp",
		"@TarsRouteKey @TarsMethodParameter(name=\"routeId\") int routeId",
		"void async_notify(@TarsCallback DemoServicePrxCallback callback",
	} {
		if !strings.Contains(prxCode, want) {
			t.Errorf("DemoServicePrx.java missing %q", want)
		}
	}

	cbBytes, err := os.ReadFile(filepath.Join(pkgDir, "DemoServicePrxCallback.java"))
	if err != nil {
		t.Fatalf("read DemoServicePrxCallback.java: %v", err)
	}
	if !strings.Contains(string(cbBytes), "public abstract void callback_echo(int ret, Payload rsp);") {
		t.Errorf("unexpected DemoServicePrxCallback.java:\n%s", string(cbBytes))
	}

	// Test servant mode
	servantDir := t.TempDir()
	sgen := NewGenerator(servantDir)
	sgen.SetPackagePrefix("com.qq.tars.test")
	if err := sgen.SetMode(ModeServant); err != nil {
		t.Fatalf("SetMode servant failed: %v", err)
	}
	if err := sgen.Generate(doc, "demo"); err != nil {
		t.Fatalf("generate servant failed: %v", err)
	}

	sPkgDir := filepath.Join(servantDir, "com", "qq", "tars", "test", "demoapp")
	if _, err := os.Stat(filepath.Join(sPkgDir, "DemoServiceServant.java")); err != nil {
		t.Fatalf("expected DemoServiceServant.java in servant mode: %v", err)
	}
	if _, err := os.Stat(filepath.Join(sPkgDir, "DemoServiceServantDispatcher.java")); err != nil {
		t.Fatalf("expected DemoServiceServantDispatcher.java in servant mode: %v", err)
	}
	if _, err := os.Stat(filepath.Join(sPkgDir, "DemoServicePrx.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServicePrx.java to not exist in servant mode")
	}
	if _, err := os.Stat(filepath.Join(sPkgDir, "DemoServicePrxProxy.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServicePrxProxy.java to not exist in servant mode")
	}
}

func TestGenerateJavaZeroReflectionServantAndProxy(t *testing.T) {
	idl := `
module FullApp
{
	enum Color
	{
		RED = 1,
		GREEN = 2
	};

	struct Item
	{
		0 require int id;
		1 optional string name = "item";
		2 optional vector<byte> raw;
		3 optional Color color = RED;
	};

	interface FullService
	{
		void ping();
		void voidWithOut(int a, out string msg, out vector<byte> data);
		int echoAll(
			Item req,
			vector<byte> rawIn,
			vector<int> nums,
			map<string, string> strMap,
			map<int, Item> itemMap,
			Color c,
			unsigned byte ub,
			unsigned short us,
			unsigned int ui,
			out Item rsp,
			out vector<byte> rawOut,
			out vector<Item> itemsOut,
			out map<string, string> strMapOut,
			out map<int, Item> itemMapOut,
			out Color colorOut
		);
		string routedCall(routekey long userId, out string detail, string suffix);
		vector<byte> fetchBytes(int limit);
		bool checkFlag();
	};
};
`
	p := parser.NewParser(idl, "full.tars", nil)
	doc, err := p.ParseString(idl)
	if err != nil {
		t.Fatalf("parse failed: %v", err)
	}

	outDir := t.TempDir()
	gen := NewGenerator(outDir)
	gen.SetPackagePrefix("com.qq.tars.gen.")
	if err := gen.SetMode(ModeAll); err != nil {
		t.Fatalf("SetMode failed: %v", err)
	}
	if err := gen.Generate(doc, "full"); err != nil {
		t.Fatalf("Generate failed: %v", err)
	}

	pkgDir := filepath.Join(outDir, "com", "qq", "tars", "gen", "fullapp")

	// 1. Verify all 5 interface files + struct + enum exist
	expectedFiles := []string{
		"Color.java",
		"Item.java",
		"FullServiceServant.java",
		"FullServiceServantDispatcher.java",
		"FullServicePrx.java",
		"FullServicePrxProxy.java",
		"FullServicePrxCallback.java",
	}
	for _, f := range expectedFiles {
		if _, err := os.Stat(filepath.Join(pkgDir, f)); err != nil {
			t.Fatalf("expected %s to exist: %v", f, err)
		}
	}

	// 2. Verify FullServiceServant.java
	servantCode := mustReadFile(t, filepath.Join(pkgDir, "FullServiceServant.java"))
	for _, want := range []string{
		"public interface FullServiceServant extends TarsDispatchableServant",
		"default TarsServantDispatcher<FullServiceServant> _tarsDispatcher()",
		"return new FullServiceServantDispatcher(this);",
		"default TarsServantDispatcher<FullServiceServant> _tarsDispatcher(Object target)",
		"return new FullServiceServantDispatcher((FullServiceServant) target);",
	} {
		if !strings.Contains(servantCode, want) {
			t.Errorf("FullServiceServant.java missing %q\n%s", want, servantCode)
		}
	}

	// 3. Verify FullServiceServantDispatcher.java
	dispCode := mustReadFile(t, filepath.Join(pkgDir, "FullServiceServantDispatcher.java"))
	for _, want := range []string{
		"public final class FullServiceServantDispatcher implements TarsServantDispatcher<FullServiceServant>",
		"public FullServiceServantDispatcher(FullServiceServant impl)",
		"public Class<FullServiceServant> apiClass()",
		"return FullServiceServant.class;",
		"public FullServiceServant servantImpl()",
		"return this._tars_impl;",
		"public TarsBodyWriter dispatch(",
		"case \"ping\":",
		"this._tars_impl.ping();",
		"case \"voidWithOut\":",
		"final Holder<String> _tars_p2 = new Holder<String>(_tars_is.readString(2, false));",
		"final Holder<byte[]> _tars_p3 = new Holder<byte[]>(_tars_is.read((byte[]) null, 3, false));",
		"if (_tars_p2.value != null)",
		"_tars_os.write(_tars_p2.value, 2);",
		"_tars_os.write(_tars_p3.value, 3);",
		"case \"echoAll\":",
		"_tars_is.read((byte[]) null, 2, false)",
		"_tars_is.readArray(_tars_cache_2_p3, 3, false)",
		"_tars_is.readStringMap(4, false)",
		"_tars_is.readMap(_tars_cache_2_p5, 5, false)",
		"_tars_is.read(0, 6, false)",
		"_tars_is.read((short)0, 7, false)",
		"_tars_is.read(0, 8, false)",
		"_tars_is.read(0L, 9, false)",
		"final Holder<Item> _tars_p10 = new Holder<Item>((Item) _tars_is.read(_tars_cache_2_p10, 10, false));",
		"final Holder<java.util.List<Item>> _tars_p12 = new Holder<java.util.List<Item>>(_tars_is.readArray(_tars_cache_2_p12, 12, false));",
		"final Holder<java.util.Map<String, String>> _tars_p13 = new Holder<java.util.Map<String, String>>(_tars_is.readStringMap(13, false));",
		"final Holder<java.util.Map<Integer, Item>> _tars_p14 = new Holder<java.util.Map<Integer, Item>>(_tars_is.readMap(_tars_cache_2_p14, 14, false));",
		"final Holder<Integer> _tars_p15 = new Holder<Integer>(_tars_is.read(0, 15, false));",
		"final int _tars_ret = this._tars_impl.echoAll(",
		"if (_tars_resp != null && _tars_resp.isAsyncMode())",
		"_tars_os.write(_tars_ret, 0);",
		"case \"fetchBytes\":",
		"final byte[] _tars_ret = this._tars_impl.fetchBytes(_tars_p1);",
		"if (_tars_ret != null)",
		"case \"checkFlag\":",
		"final boolean _tars_ret = this._tars_impl.checkFlag();",
		"return TarsServantDispatcher.NO_FUNC;",
	} {
		if !strings.Contains(dispCode, want) {
			t.Errorf("FullServiceServantDispatcher.java missing %q\n%s", want, dispCode)
		}
	}

	// 4. Verify FullServicePrx.java
	prxCode := mustReadFile(t, filepath.Join(pkgDir, "FullServicePrx.java"))
	for _, want := range []string{
		"TarsProxyDescriptor<FullServicePrx> PROXY =",
		"TarsProxyDescriptor.of(FullServicePrx.class, FullServicePrxProxy::new);",
		"CompletableFuture<Void> promise_ping();",
		"CompletableFuture<byte[]> promise_fetchBytes(",
		"CompletableFuture<Boolean> promise_checkFlag();",
	} {
		if !strings.Contains(prxCode, want) {
			t.Errorf("FullServicePrx.java missing %q\n%s", want, prxCode)
		}
	}

	// 5. Verify FullServicePrxProxy.java
	proxyCode := mustReadFile(t, filepath.Join(pkgDir, "FullServicePrxProxy.java"))
	for _, want := range []string{
		"public final class FullServicePrxProxy extends AbstractTarsProxy implements FullServicePrx",
		"public FullServicePrxProxy(TarsProxyInvoker invoker)",
		"super(invoker);",
		// 0-param void sync & promise pass null writer & null reader
		"this.invoker.<Void>invokeSync(\"ping\", null, null, _tars_ctx);",
		"return this.invoker.<Void>invokePromise(\"ping\", null, null, _tars_ctx);",
		// oneway null check in async
		"_tars_cb == null ? null : (_tars_is -> {",
		"_tars_cb.callback_ping();",
		// voidWithOut has non-null reader returning null (Void)
		"TarsBodyReader<Void> _tars_reader = _tars_is -> {",
		"return null;",
		// routedCall: in param 1 (routeKey), out param 2, in param 3 -> async must write tag 1 & tag 3, read tag 2!
		"withRouteKey(_tars_ctx, _tars_p1)",
		"_tars_os.write(_tars_p1, 1);",
		"_tars_os.write(_tars_p3, 3);",
		"String _tars_o2 = _tars_is.readString(2, false);",
		"_tars_cb.callback_routedCall(_tars_ret, _tars_o2);",
		// checkFlag primitive boolean return safe unboxing
		"Boolean _tars_res = this.invoker.<Boolean>invokeSync(\"checkFlag\", null, _tars_reader, _tars_ctx);",
		"return _tars_res != null ? _tars_res.booleanValue() : false;",
		// fetchBytes returns byte[] directly
		"return this.invoker.<byte[]>invokeSync(\"fetchBytes\", _tars_writer, _tars_reader, _tars_ctx);",
	} {
		if !strings.Contains(proxyCode, want) {
			t.Errorf("FullServicePrxProxy.java missing %q\n%s", want, proxyCode)
		}
	}

	// 6. Verify ZERO reflection / ZERO forbidden runtime imports in ALL generated files
	assertNoForbiddenRefs(t, pkgDir)
}

func TestGenerateJavaCollisionsAndCrossNamespace(t *testing.T) {
	tmpDir := t.TempDir()
	commonTars := `
module CommonNs
{
	enum ErrCode
	{
		OK = 0,
		FAIL = 1
	};

	struct SharedDto
	{
		0 require int code;
		1 optional string info = "";
	};
};
`
	if err := os.WriteFile(filepath.Join(tmpDir, "Common.tars"), []byte(commonTars), 0644); err != nil {
		t.Fatalf("write Common.tars: %v", err)
	}

	svcTars := `
#include "Common.tars"
module SvcNs
{
	struct Request
	{
		0 require int id;
	};

	struct Response
	{
		0 require int id;
	};

	interface TrickyService
	{
		int collide(
			int os,
			string is,
			CommonNs::SharedDto request,
			CommonNs::ErrCode response,
			string impl,
			string ctx,
			string callback,
			out string ret,
			out CommonNs::SharedDto outDto
		);
		void onlyOut(out int ret);
	};
};
`
	svcPath := filepath.Join(tmpDir, "Service.tars")
	if err := os.WriteFile(svcPath, []byte(svcTars), 0644); err != nil {
		t.Fatalf("write Service.tars: %v", err)
	}

	p := parser.NewParser(svcTars, svcPath, []string{tmpDir})
	doc, err := p.Parse()
	if err != nil {
		t.Fatalf("parse Service.tars failed: %v", err)
	}

	outDir := t.TempDir()
	gen := NewGenerator(outDir)
	gen.SetPackagePrefix("com.example.")
	if err := gen.Generate(doc, "Service"); err != nil {
		t.Fatalf("generate Service failed: %v", err)
	}

	pkgDir := filepath.Join(outDir, "com", "example", "svcns")

	prxCode := mustReadFile(t, filepath.Join(pkgDir, "TrickyServicePrx.java"))
	for _, want := range []string{
		"@TarsContext java.util.Map<String, String> _tars_ctx",
		"@TarsCallback TrickyServicePrxCallback _tars_callback",
		"com.example.commonns.SharedDto",
	} {
		if !strings.Contains(prxCode, want) {
			t.Errorf("TrickyServicePrx.java missing %q\n%s", want, prxCode)
		}
	}

	cbCode := mustReadFile(t, filepath.Join(pkgDir, "TrickyServicePrxCallback.java"))
	if !strings.Contains(cbCode, "public abstract void callback_collide(int _tars_ret, String ret, com.example.commonns.SharedDto outDto);") {
		t.Errorf("TrickyServicePrxCallback.java did not avoid ret param collision:\n%s", cbCode)
	}
	if !strings.Contains(cbCode, "public abstract void callback_onlyOut(int ret);") {
		t.Errorf("TrickyServicePrxCallback.java unexpected callback_onlyOut:\n%s", cbCode)
	}

	dispCode := mustReadFile(t, filepath.Join(pkgDir, "TrickyServiceServantDispatcher.java"))
	for _, want := range []string{
		"private static final com.example.commonns.SharedDto _tars_cache_0_p3;",
		"_tars_cache_0_p3 = new com.example.commonns.SharedDto();",
		"(com.example.commonns.SharedDto) _tars_is.read(_tars_cache_0_p3, 3, false)",
		"int _tars_p4 = _tars_is.read(0, 4, false);",
		"final Holder<com.example.commonns.SharedDto> _tars_p9 = new Holder<com.example.commonns.SharedDto>((com.example.commonns.SharedDto) _tars_is.read(_tars_cache_0_p9, 9, false));",
	} {
		if !strings.Contains(dispCode, want) {
			t.Errorf("TrickyServiceServantDispatcher.java missing %q\n%s", want, dispCode)
		}
	}

	proxyCode := mustReadFile(t, filepath.Join(pkgDir, "TrickyServicePrxProxy.java"))
	for _, want := range []string{
		"private static final com.example.commonns.SharedDto _tars_cache_0_p9;",
		// onlyOut async has 0 in-params so writer must be null!
		"this.invoker.invokeAsync(\"onlyOut\", null, _tars_cb, _tars_onSuccess, _tars_ctx);",
	} {
		if !strings.Contains(proxyCode, want) {
			t.Errorf("TrickyServicePrxProxy.java missing %q\n%s", want, proxyCode)
		}
	}

	assertNoForbiddenRefs(t, pkgDir)
}

func TestGenerateJavaPackageOverride(t *testing.T) {
	idl := `
module tars
{
	struct EndpointF
	{
		0 require string host;
		1 require int port;
	};

	interface QueryF
	{
		vector<EndpointF> findObjectById(string id);
	};
};
`
	p := parser.NewParser(idl, "QueryF.tars", nil)
	doc, err := p.ParseString(idl)
	if err != nil {
		t.Fatalf("parse failed: %v", err)
	}

	outDir := t.TempDir()
	gen := NewGenerator(outDir)
	gen.SetPackageName("com.qq.tars.support.query.prx")
	if err := gen.SetMode(ModeClient); err != nil {
		t.Fatalf("SetMode failed: %v", err)
	}
	if err := gen.Generate(doc, "QueryF"); err != nil {
		t.Fatalf("Generate failed: %v", err)
	}

	pkgDir := filepath.Join(outDir, "com", "qq", "tars", "support", "query", "prx")
	for _, f := range []string{"EndpointF.java", "QueryFPrx.java", "QueryFPrxProxy.java", "QueryFPrxCallback.java"} {
		code := mustReadFile(t, filepath.Join(pkgDir, f))
		if !strings.Contains(code, "package com.qq.tars.support.query.prx;") {
			t.Errorf("%s missing exact package override:\n%s", f, code)
		}
	}
}

func mustReadFile(t *testing.T, path string) string {
	t.Helper()
	b, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read %s: %v", path, err)
	}
	return string(b)
}

func assertNoForbiddenRefs(t *testing.T, dir string) {
	t.Helper()
	forbidden := []string{
		"java.lang.reflect",
		"java.lang.invoke",
		"Proxy.newProxyInstance",
		"MethodHandles",
		"AnalystManager",
		"com.qq.tars.rpc.netty",
		"com.qq.tars.server.",
		"com.qq.tars.client.rpc",
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatalf("read dir %s: %v", dir, err)
	}
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".java") {
			continue
		}
		code := mustReadFile(t, filepath.Join(dir, e.Name()))
		for _, bad := range forbidden {
			if strings.Contains(code, bad) {
				t.Errorf("%s contains forbidden reflection/runtime reference %q", e.Name(), bad)
			}
		}
	}
}
