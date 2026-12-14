#include <atomic>
#include <iostream>
#include <string>
#include <vector>

#include "interop.h"
#include "servant/Application.h"

using namespace std;
using namespace tars;
using namespace InteropApp;

static std::atomic<tars::Int32> g_onewayCount{0};

class InteropServiceImp : public InteropService
{
public:
    void initialize() override {}
    void destroy() override {}

    tars::Int32 echoPayload(
        const ComplexPayload &req,
        ComplexPayload &rsp,
        tars::TarsCurrentPtr current) override
    {
        (void)current;
        rsp = req;
        return 0;
    }

    std::string computeAndSplit(
        tars::Int32 a,
        tars::Int64 b,
        const std::string &prefix,
        tars::Int64 &sum,
        std::string &combined,
        NestedItem &item,
        tars::TarsCurrentPtr current) override
    {
        (void)current;
        sum = static_cast<tars::Int64>(a) + b;
        combined = prefix + ":" + std::to_string(sum);
        item.id = a;
        item.label = prefix;
        item.payload = vector<tars::Char>{
            static_cast<tars::Char>(0x00),
            static_cast<tars::Char>(0x01),
            static_cast<tars::Char>(0x7f),
            static_cast<tars::Char>(static_cast<int8_t>(-128)),
            static_cast<tars::Char>(static_cast<int8_t>(-1)),
        };
        item.color = COLOR_BLUE;
        return prefix + "=" + std::to_string(sum);
    }

    tars::Int32 echoContainers(
        const vector<tars::Char> &data,
        const vector<tars::Int32> &nums,
        const vector<std::string> &words,
        const map<std::string, std::string> &kv,
        const map<tars::Int32, NestedItem> &itemMap,
        vector<tars::Char> &outData,
        vector<tars::Int32> &outNums,
        vector<std::string> &outWords,
        map<std::string, std::string> &outKv,
        map<tars::Int32, NestedItem> &outItemMap,
        tars::TarsCurrentPtr current) override
    {
        (void)current;
        outData = data;
        outNums = nums;
        outWords = words;
        outKv = kv;
        outItemMap = itemMap;
        return static_cast<tars::Int32>(
            data.size() + nums.size() + words.size() + kv.size() + itemMap.size());
    }

    tars::Int32 checkOptionalDefaults(
        const ComplexPayload &partial,
        tars::Int32 &seenOptInt,
        std::string &seenOptStr,
        Color &seenColor,
        tars::TarsCurrentPtr current) override
    {
        (void)current;
        seenOptInt = partial.optInt;
        seenOptStr = partial.optStr;
        seenColor = partial.color;
        return partial.iVal;
    }

    tars::Int32 returnErrorCode(
        tars::Int32 code,
        const std::string &msg,
        std::string &detail,
        tars::TarsCurrentPtr current) override
    {
        (void)current;
        detail = "err:" + msg;
        return code;
    }

    void notifyOneway(
        tars::Int32 seq,
        const std::string &note,
        tars::TarsCurrentPtr current) override
    {
        (void)seq;
        (void)note;
        (void)current;
        g_onewayCount.fetch_add(1, std::memory_order_seq_cst);
    }

    tars::Int32 getOnewayCount(tars::TarsCurrentPtr current) override
    {
        (void)current;
        return g_onewayCount.load(std::memory_order_seq_cst);
    }
};

class InteropServer : public Application
{
public:
    void initialize() override
    {
        addServant<InteropServiceImp>(
            ServerConfig::Application + "." + ServerConfig::ServerName + ".InteropObj");
    }

    void destroyApp() override {}
};

InteropServer g_app;

int main(int argc, char *argv[])
{
    try
    {
        g_app.main(argc, argv);
        g_app.waitForShutdown();
    }
    catch (std::exception &e)
    {
        cerr << "std::exception: " << e.what() << endl;
        return 1;
    }
    catch (...)
    {
        cerr << "unknown exception" << endl;
        return 1;
    }
    return 0;
}
