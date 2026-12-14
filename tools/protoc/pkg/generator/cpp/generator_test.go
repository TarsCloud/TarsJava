package cpp

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/parser"
)

func TestGenerateTarsCppProxyAndDispatch(t *testing.T) {
	idl := `
module DemoApp
{
	enum Status
	{
		STATUS_OK = 1,
		STATUS_ERR = 2
	};

	struct Item
	{
		0 require int id;
		1 optional string label = "def";
		2 optional vector<byte> raw;
		3 optional Status status = STATUS_OK;
	};

	struct Payload
	{
		0 require bool ok;
		1 optional int count = 42;
		2 optional Item item;
		3 optional map<int, Item> items;
	};

	interface DemoService
	{
		int echo(Payload req, out Payload rsp);
		void notify(int seq);
	};
};
`
	p := parser.NewParser(idl, "demo.tars", nil)
	doc, err := p.ParseString(idl)
	if err != nil {
		t.Fatalf("parse failed: %v", err)
	}

	tmpDir := t.TempDir()
	gen := NewGenerator(tmpDir)
	if err := gen.Generate(doc, "demo"); err != nil {
		t.Fatalf("generate failed: %v", err)
	}

	outPath := filepath.Join(tmpDir, "demo.h")
	data, err := os.ReadFile(outPath)
	if err != nil {
		t.Fatalf("read generated file: %v", err)
	}
	code := string(data)

	mustContain := []string{
		`#include "servant/ServantProxy.h"`,
		`#include "servant/Servant.h"`,
		`if (count != 42)`,
		`_os.write((tars::Int32)status, 3);`,
		`tars::Int32 eTemp3 = (tars::Int32)status;`,
		`class DemoServiceProxy : public tars::ServantProxy`,
		`typedef tars::TC_AutoPtr<DemoServiceProxy> DemoServicePrx;`,
		`tars_invoke(tars::TARSNORMAL, "echo"`,
		`tars_invoke_async(callback ? tars::TARSNORMAL : tars::TARSONEWAY, "notify"`,
		`class DemoService : public tars::Servant`,
		`int onDispatch(tars::TarsCurrentPtr _current, vector<char> &_sResponseBuffer)`,
		`UniAttribute<tars::BufferWriterVector, tars::BufferReader> _tarsAttr_;`,
	}
	for _, want := range mustContain {
		if !strings.Contains(code, want) {
			t.Errorf("generated C++ header missing expected snippet %q", want)
		}
	}
}
