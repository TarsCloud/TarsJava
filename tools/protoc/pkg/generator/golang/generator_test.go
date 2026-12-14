package golang

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/parser"
)

func TestGenerateTarsGoProxyAndDispatch(t *testing.T) {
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

	outPath := filepath.Join(tmpDir, "demoapp", "demo.go")
	data, err := os.ReadFile(outPath)
	if err != nil {
		t.Fatalf("read generated file: %v", err)
	}
	code := string(data)

	mustContain := []string{
		"package demoapp",
		"Status_STATUS_OK",
		"Status_STATUS_ERR Status = 2",
		"st.Status = Status_STATUS_OK",
		"st.Count = 42",
		"WriteBlock(buf *codec.Buffer, tag byte) error",
		"ReadBlock(readBuf *codec.Reader, tag byte, require bool) error",
		"buf.WriteHead(codec.SimpleList, 2)",
		"buf.WriteSliceInt8(",
		"readBuf.ReadSliceInt8(",
		"type DemoServiceServant interface",
		"type DemoServiceServantWithContext interface",
		"func NewDemoServiceClient(",
		"func (obj *DemoService) EchoWithContext(",
		"func (obj *DemoService) NotifyOneWayWithContext(",
		"func (obj *DemoService) Dispatch(",
		"obj.servant.TarsInvoke(tarsCtx, 0, \"echo\"",
		"obj.servant.TarsInvoke(tarsCtx, 1, \"notify\"",
	}
	for _, want := range mustContain {
		if !strings.Contains(code, want) {
			t.Errorf("generated Go code missing expected snippet %q", want)
		}
	}
}
