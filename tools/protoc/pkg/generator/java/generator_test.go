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
	// Servant must NOT be generated in client mode
	if _, err := os.Stat(filepath.Join(pkgDir, "DemoServiceServant.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServiceServant.java to not exist in client mode")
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
	if _, err := os.Stat(filepath.Join(sPkgDir, "DemoServicePrx.java")); !os.IsNotExist(err) {
		t.Fatalf("expected DemoServicePrx.java to not exist in servant mode")
	}
}
