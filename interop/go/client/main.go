package main

import (
	"context"
	"fmt"
	"math"
	"os"
	"reflect"
	"strings"
	"time"

	"github.com/TarsCloud/TarsGo/tars"

	"tars-interop-go/gen/interopapp"
)

const servantObj = "InteropApp.InteropServer.InteropObj"

func assertEq(name string, got, want interface{}) {
	if !reflect.DeepEqual(got, want) {
		fmt.Fprintf(os.Stderr, "ASSERTION FAILED [%s]:\n  got:  %#v\n  want: %#v\n", name, got, want)
		os.Exit(1)
	}
}

func assertFloatEq(name string, got, want, eps float64) {
	if math.Abs(got-want) > eps {
		fmt.Fprintf(os.Stderr, "ASSERTION FAILED [%s]: got=%v want=%v\n", name, got, want)
		os.Exit(1)
	}
}

func buildSamplePayload() interopapp.ComplexPayload {
	return interopapp.ComplexPayload{
		Flag:   true,
		BVal:   -42,
		SVal:   -12345,
		IVal:   987654321,
		LVal:   -9000000000123,
		FVal:   3.25,
		DVal:   -123456.7890125,
		StrVal: "hello-tars-跨语言-🚀",
		OptInt: 777,
		OptStr: "custom-opt",
		Color:  interopapp.Color_COLOR_BLUE,
		Nested: interopapp.NestedItem{
			Id:      101,
			Label:   "inner-node",
			Payload: []int8{0, 1, 2, 127, -128, -1},
			Color:   interopapp.Color_COLOR_RED,
		},
		RawBytes: []int8{0, 1, 2, 127, -128, -2, -1},
		Numbers:  []int32{-10, 0, 42, 100000},
		Tags:     []string{"alpha", "", "gamma-中文"},
		Meta: map[string]string{
			"env":   "interop",
			"lang":  "tri",
			"empty": "",
		},
		Items: map[int32]interopapp.NestedItem{
			1: {Id: 1, Label: "one", Payload: []int8{10, 20}, Color: interopapp.Color_COLOR_RED},
			2: {Id: 2, Label: "two", Payload: []int8{-1, 0}, Color: interopapp.Color_COLOR_GREEN},
		},
	}
}

func main() {
	if len(os.Args) < 2 {
		fmt.Fprintf(os.Stderr, "usage: %s <host:port>\n", os.Args[0])
		os.Exit(2)
	}
	hostPort := os.Args[1]
	idx := strings.LastIndex(hostPort, ":")
	if idx < 0 {
		fmt.Fprintf(os.Stderr, "invalid host:port: %s\n", hostPort)
		os.Exit(2)
	}
	host := hostPort[:idx]
	port := hostPort[idx+1:]

	comm := tars.NewCommunicator()
	obj := fmt.Sprintf("%s@tcp -h %s -p %s -t 10000", servantObj, host, port)
	client := interopapp.NewInteropServiceClient(obj, comm)

	// 1. tars_ping
	if err := client.TarsPing(); err != nil {
		fmt.Fprintf(os.Stderr, "tars_ping failed: %v\n", err)
		os.Exit(1)
	}

	// 2. echoPayload
	req := buildSamplePayload()
	var rsp interopapp.ComplexPayload
	ret, err := client.EchoPayload(&req, &rsp)
	if err != nil {
		fmt.Fprintf(os.Stderr, "EchoPayload failed: %v\n", err)
		os.Exit(1)
	}
	assertEq("EchoPayload.ret", ret, int32(0))
	assertFloatEq("EchoPayload.FVal", float64(rsp.FVal), float64(req.FVal), 1e-6)
	assertFloatEq("EchoPayload.DVal", rsp.DVal, req.DVal, 1e-9)
	assertEq("EchoPayload.rsp", rsp, req)

	// 3. computeAndSplit
	var sum int64
	var combined string
	var item interopapp.NestedItem
	retStr, err := client.ComputeAndSplit(17, 5000000000, "calc", &sum, &combined, &item)
	if err != nil {
		fmt.Fprintf(os.Stderr, "ComputeAndSplit failed: %v\n", err)
		os.Exit(1)
	}
	assertEq("ComputeAndSplit.ret", retStr, "calc=5000000017")
	assertEq("ComputeAndSplit.sum", sum, int64(5000000017))
	assertEq("ComputeAndSplit.combined", combined, "calc:5000000017")
	assertEq("ComputeAndSplit.item", item, interopapp.NestedItem{
		Id:      17,
		Label:   "calc",
		Payload: []int8{0, 1, 127, -128, -1},
		Color:   interopapp.Color_COLOR_BLUE,
	})

	// 4. echoContainers
	inData := []int8{0, 0x11, 0x7f, -128, -2, -1}
	inNums := []int32{-100, 0, 1, 99999}
	inWords := []string{"one", "", "三"}
	inKv := map[string]string{"k1": "v1", "k2": "值2"}
	inItems := map[int32]interopapp.NestedItem{
		10: {Id: 10, Label: "ten", Payload: []int8{1, 2, 3}, Color: interopapp.Color_COLOR_RED},
		20: {Id: 20, Label: "twenty", Payload: []int8{-86, -69}, Color: interopapp.Color_COLOR_GREEN},
	}
	var outData []int8
	var outNums []int32
	var outWords []string
	var outKv map[string]string
	var outItems map[int32]interopapp.NestedItem
	total, err := client.EchoContainers(
		inData, inNums, inWords, inKv, inItems,
		&outData, &outNums, &outWords, &outKv, &outItems,
	)
	if err != nil {
		fmt.Fprintf(os.Stderr, "EchoContainers failed: %v\n", err)
		os.Exit(1)
	}
	expectedTotal := int32(len(inData) + len(inNums) + len(inWords) + len(inKv) + len(inItems))
	assertEq("EchoContainers.total", total, expectedTotal)
	assertEq("EchoContainers.data", outData, inData)
	assertEq("EchoContainers.nums", outNums, inNums)
	assertEq("EchoContainers.words", outWords, inWords)
	assertEq("EchoContainers.kv", outKv, inKv)
	assertEq("EchoContainers.items", outItems, inItems)

	// 5a. checkOptionalDefaults (defaults omitted on wire)
	var partial interopapp.ComplexPayload
	partial.ResetDefault()
	partial.Flag = false
	partial.BVal = 1
	partial.SVal = 2
	partial.IVal = 303
	partial.LVal = 4
	partial.FVal = 0.5
	partial.DVal = 1.5
	partial.StrVal = "req-only"

	var seenOptInt int32
	var seenOptStr string
	var seenColor interopapp.Color
	seenIVal, err := client.CheckOptionalDefaults(&partial, &seenOptInt, &seenOptStr, &seenColor)
	if err != nil {
		fmt.Fprintf(os.Stderr, "CheckOptionalDefaults(default) failed: %v\n", err)
		os.Exit(1)
	}
	assertEq("CheckOptionalDefaults.iVal", seenIVal, int32(303))
	assertEq("CheckOptionalDefaults.optInt", seenOptInt, int32(42))
	assertEq("CheckOptionalDefaults.optStr", seenOptStr, "tars-default")
	assertEq("CheckOptionalDefaults.color", seenColor, interopapp.Color_COLOR_GREEN)

	// 5b. checkOptionalDefaults (explicit zero overriding non-zero defaults)
	partial.OptInt = 0
	partial.OptStr = ""
	partial.Color = interopapp.Color_COLOR_RED
	seenIVal2, err := client.CheckOptionalDefaults(&partial, &seenOptInt, &seenOptStr, &seenColor)
	if err != nil {
		fmt.Fprintf(os.Stderr, "CheckOptionalDefaults(zero) failed: %v\n", err)
		os.Exit(1)
	}
	assertEq("CheckOptionalDefaultsZero.iVal", seenIVal2, int32(303))
	assertEq("CheckOptionalDefaultsZero.optInt", seenOptInt, int32(0))
	assertEq("CheckOptionalDefaultsZero.optStr", seenOptStr, "")
	assertEq("CheckOptionalDefaultsZero.color", seenColor, interopapp.Color_COLOR_RED)

	// 6. returnErrorCode
	var detail string
	errCode, err := client.ReturnErrorCode(-1007, "bad_input", &detail)
	if err != nil {
		fmt.Fprintf(os.Stderr, "ReturnErrorCode failed: %v\n", err)
		os.Exit(1)
	}
	assertEq("ReturnErrorCode.code", errCode, int32(-1007))
	assertEq("ReturnErrorCode.detail", detail, "err:bad_input")

	// 7. notifyOneway + getOnewayCount
	before, err := client.GetOnewayCount()
	if err != nil {
		fmt.Fprintf(os.Stderr, "GetOnewayCount(before) failed: %v\n", err)
		os.Exit(1)
	}
	if err := client.NotifyOnewayOneWayWithContext(context.Background(), 2, "go-oneway"); err != nil {
		fmt.Fprintf(os.Stderr, "NotifyOnewayOneWayWithContext failed: %v\n", err)
		os.Exit(1)
	}
	observed := before
	for i := 0; i < 100; i++ {
		observed, err = client.GetOnewayCount()
		if err == nil && observed >= before+1 {
			break
		}
		time.Sleep(20 * time.Millisecond)
	}
	if observed < before+1 {
		fmt.Fprintf(os.Stderr, "oneway call not observed: before=%d after=%d\n", before, observed)
		os.Exit(1)
	}

	fmt.Printf("GO_CLIENT_OK %s\n", hostPort)
}
