#include <chrono>
#include <cmath>
#include <cstdlib>
#include <iostream>
#include <map>
#include <string>
#include <thread>
#include <vector>

#include "interop.h"
#include "servant/Communicator.h"

using namespace std;
using namespace tars;
using namespace InteropApp;

static const string kServantObj = "InteropApp.InteropServer.InteropObj";

template <typename T>
static void assertEq(const string &name, const T &got, const T &want)
{
    if (!(got == want))
    {
        cerr << "ASSERTION FAILED [" << name << "]" << endl;
        std::exit(1);
    }
}

static void assertFloatEq(const string &name, double got, double want, double eps)
{
    if (std::fabs(got - want) > eps)
    {
        cerr << "ASSERTION FAILED [" << name << "]: got=" << got << " want=" << want << endl;
        std::exit(1);
    }
}

static vector<tars::Char> makeBytes(std::initializer_list<int> vals)
{
    vector<tars::Char> out;
    out.reserve(vals.size());
    for (int v : vals)
    {
        out.push_back(static_cast<tars::Char>(static_cast<uint8_t>(v)));
    }
    return out;
}

static ComplexPayload buildSamplePayload()
{
    ComplexPayload p;
    p.flag = true;
    p.bVal = static_cast<tars::Char>(-42);
    p.sVal = -12345;
    p.iVal = 987654321;
    p.lVal = -9000000000123LL;
    p.fVal = 3.25f;
    p.dVal = -123456.7890125;
    p.strVal = "hello-tars-跨语言-🚀";
    p.optInt = 777;
    p.optStr = "custom-opt";
    p.color = COLOR_BLUE;

    p.nested.id = 101;
    p.nested.label = "inner-node";
    p.nested.payload = makeBytes({0x00, 0x01, 0x02, 0x7f, 0x80, 0xff});
    p.nested.color = COLOR_RED;

    p.rawBytes = makeBytes({0x00, 0x01, 0x02, 0x7f, 0x80, 0xfe, 0xff});
    p.numbers = vector<tars::Int32>{-10, 0, 42, 100000};
    p.tags = vector<string>{"alpha", "", "gamma-中文"};
    p.meta["env"] = "interop";
    p.meta["lang"] = "tri";
    p.meta["empty"] = "";

    NestedItem n1;
    n1.id = 1;
    n1.label = "one";
    n1.payload = makeBytes({10, 20});
    n1.color = COLOR_RED;
    p.items[1] = n1;

    NestedItem n2;
    n2.id = 2;
    n2.label = "two";
    n2.payload = makeBytes({0xff, 0x00});
    n2.color = COLOR_GREEN;
    p.items[2] = n2;

    return p;
}

int main(int argc, char *argv[])
{
    if (argc < 2)
    {
        cerr << "usage: " << argv[0] << " <host:port>" << endl;
        return 2;
    }

    string hostPort = argv[1];
    size_t pos = hostPort.rfind(':');
    if (pos == string::npos)
    {
        cerr << "invalid host:port: " << hostPort << endl;
        return 2;
    }
    string host = hostPort.substr(0, pos);
    string port = hostPort.substr(pos + 1);

    try
    {
        Communicator comm;
        string obj = kServantObj + "@tcp -h " + host + " -p " + port + " -t 10000";
        InteropServicePrx prx = comm.stringToProxy<InteropServicePrx>(obj);
        prx->tars_connect_timeout(5000);
        prx->tars_timeout(10000);

        // 1. tars_ping
        prx->tars_ping();

        // 2. echoPayload
        ComplexPayload req = buildSamplePayload();
        ComplexPayload rsp;
        tars::Int32 ret = prx->echoPayload(req, rsp);
        assertEq<tars::Int32>("echoPayload.ret", ret, 0);
        assertFloatEq("echoPayload.fVal", rsp.fVal, req.fVal, 1e-6);
        assertFloatEq("echoPayload.dVal", rsp.dVal, req.dVal, 1e-9);
        assertEq("echoPayload.rsp", rsp, req);

        // 3. computeAndSplit
        tars::Int64 sum = 0;
        string combined;
        NestedItem item;
        string retStr = prx->computeAndSplit(17, 5000000000LL, "calc", sum, combined, item);
        assertEq<string>("computeAndSplit.ret", retStr, "calc=5000000017");
        assertEq<tars::Int64>("computeAndSplit.sum", sum, 5000000017LL);
        assertEq<string>("computeAndSplit.combined", combined, "calc:5000000017");
        assertEq<tars::Int32>("computeAndSplit.item.id", item.id, 17);
        assertEq<string>("computeAndSplit.item.label", item.label, "calc");
        assertEq("computeAndSplit.item.payload", item.payload, makeBytes({0x00, 0x01, 0x7f, 0x80, 0xff}));
        assertEq("computeAndSplit.item.color", item.color, COLOR_BLUE);

        // 4. echoContainers
        vector<tars::Char> inData = makeBytes({0x00, 0x11, 0x7f, 0x80, 0xfe, 0xff});
        vector<tars::Int32> inNums = {-100, 0, 1, 99999};
        vector<string> inWords = {"one", "", "三"};
        map<string, string> inKv = {{"k1", "v1"}, {"k2", "值2"}};
        map<tars::Int32, NestedItem> inItems;
        {
            NestedItem a;
            a.id = 10;
            a.label = "ten";
            a.payload = makeBytes({1, 2, 3});
            a.color = COLOR_RED;
            inItems[10] = a;

            NestedItem b;
            b.id = 20;
            b.label = "twenty";
            b.payload = makeBytes({0xaa, 0xbb});
            b.color = COLOR_GREEN;
            inItems[20] = b;
        }
        vector<tars::Char> outData;
        vector<tars::Int32> outNums;
        vector<string> outWords;
        map<string, string> outKv;
        map<tars::Int32, NestedItem> outItems;
        tars::Int32 total = prx->echoContainers(
            inData, inNums, inWords, inKv, inItems,
            outData, outNums, outWords, outKv, outItems);
        tars::Int32 expectedTotal = static_cast<tars::Int32>(
            inData.size() + inNums.size() + inWords.size() + inKv.size() + inItems.size());
        assertEq("echoContainers.total", total, expectedTotal);
        assertEq("echoContainers.data", outData, inData);
        assertEq("echoContainers.nums", outNums, inNums);
        assertEq("echoContainers.words", outWords, inWords);
        assertEq("echoContainers.kv", outKv, inKv);
        assertEq("echoContainers.items", outItems, inItems);

        // 5a. checkOptionalDefaults (defaults omitted on wire)
        ComplexPayload partial;
        partial.flag = false;
        partial.bVal = 1;
        partial.sVal = 2;
        partial.iVal = 303;
        partial.lVal = 4;
        partial.fVal = 0.5f;
        partial.dVal = 1.5;
        partial.strVal = "req-only";

        tars::Int32 seenOptInt = -1;
        string seenOptStr;
        Color seenColor = COLOR_RED;
        tars::Int32 seenIVal = prx->checkOptionalDefaults(partial, seenOptInt, seenOptStr, seenColor);
        assertEq<tars::Int32>("checkOptionalDefaults.iVal", seenIVal, 303);
        assertEq<tars::Int32>("checkOptionalDefaults.optInt", seenOptInt, 42);
        assertEq<string>("checkOptionalDefaults.optStr", seenOptStr, "tars-default");
        assertEq("checkOptionalDefaults.color", seenColor, COLOR_GREEN);

        // 5b. checkOptionalDefaults (explicit zero overriding non-zero defaults)
        partial.optInt = 0;
        partial.optStr = "";
        partial.color = COLOR_RED;
        tars::Int32 seenIVal2 = prx->checkOptionalDefaults(partial, seenOptInt, seenOptStr, seenColor);
        assertEq<tars::Int32>("checkOptionalDefaultsZero.iVal", seenIVal2, 303);
        assertEq<tars::Int32>("checkOptionalDefaultsZero.optInt", seenOptInt, 0);
        assertEq<string>("checkOptionalDefaultsZero.optStr", seenOptStr, "");
        assertEq("checkOptionalDefaultsZero.color", seenColor, COLOR_RED);

        // 6. returnErrorCode
        string detail;
        tars::Int32 errCode = prx->returnErrorCode(-1007, "bad_input", detail);
        assertEq<tars::Int32>("returnErrorCode.code", errCode, -1007);
        assertEq<string>("returnErrorCode.detail", detail, "err:bad_input");

        // 7. notifyOneway + getOnewayCount
        tars::Int32 before = prx->getOnewayCount();
        prx->async_notifyOneway(nullptr, 3, "cpp-oneway");
        tars::Int32 observed = before;
        for (int i = 0; i < 100; ++i)
        {
            observed = prx->getOnewayCount();
            if (observed >= before + 1)
            {
                break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(20));
        }
        if (observed < before + 1)
        {
            cerr << "oneway call not observed: before=" << before << " after=" << observed << endl;
            return 1;
        }

        cout << "CPP_CLIENT_OK " << hostPort << endl;
    }
    catch (const std::exception &ex)
    {
        cerr << "C++ client exception: " << ex.what() << endl;
        return 1;
    }
    return 0;
}
