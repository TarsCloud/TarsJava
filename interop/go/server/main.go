package main

import (
	"fmt"
	"sync/atomic"

	"github.com/TarsCloud/TarsGo/tars"

	"tars-interop-go/gen/interopapp"
)

type interopImp struct {
	onewayCount atomic.Int32
}

func (s *interopImp) EchoPayload(req *interopapp.ComplexPayload, rsp *interopapp.ComplexPayload) (int32, error) {
	*rsp = *req
	return 0, nil
}

func (s *interopImp) ComputeAndSplit(
	a int32,
	b int64,
	prefix string,
	sum *int64,
	combined *string,
	item *interopapp.NestedItem,
) (string, error) {
	total := int64(a) + b
	*sum = total
	*combined = fmt.Sprintf("%s:%d", prefix, total)
	*item = interopapp.NestedItem{
		Id:      a,
		Label:   prefix,
		Payload: []int8{0, 1, 127, -128, -1},
		Color:   interopapp.Color_COLOR_BLUE,
	}
	return fmt.Sprintf("%s=%d", prefix, total), nil
}

func (s *interopImp) EchoContainers(
	data []int8,
	nums []int32,
	words []string,
	kv map[string]string,
	itemMap map[int32]interopapp.NestedItem,
	outData *[]int8,
	outNums *[]int32,
	outWords *[]string,
	outKv *map[string]string,
	outItemMap *map[int32]interopapp.NestedItem,
) (int32, error) {
	*outData = data
	*outNums = nums
	*outWords = words
	*outKv = kv
	*outItemMap = itemMap
	total := int32(len(data) + len(nums) + len(words) + len(kv) + len(itemMap))
	return total, nil
}

func (s *interopImp) CheckOptionalDefaults(
	partial *interopapp.ComplexPayload,
	seenOptInt *int32,
	seenOptStr *string,
	seenColor *interopapp.Color,
) (int32, error) {
	*seenOptInt = partial.OptInt
	*seenOptStr = partial.OptStr
	*seenColor = partial.Color
	return partial.IVal, nil
}

func (s *interopImp) ReturnErrorCode(code int32, msg string, detail *string) (int32, error) {
	*detail = "err:" + msg
	return code, nil
}

func (s *interopImp) NotifyOneway(seq int32, note string) error {
	_ = seq
	_ = note
	s.onewayCount.Add(1)
	return nil
}

func (s *interopImp) GetOnewayCount() (int32, error) {
	return s.onewayCount.Load(), nil
}

func main() {
	cfg := tars.GetServerConfig()
	imp := &interopImp{}
	app := interopapp.NewInteropService()
	app.AddServant(imp, cfg.App+"."+cfg.Server+".InteropObj")
	tars.Run()
}
