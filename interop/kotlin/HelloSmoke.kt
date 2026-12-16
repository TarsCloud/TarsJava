import com.qq.tars.client.CommunicatorConfig
import com.qq.tars.client.CommunicatorFactory
import com.qq.tars.client.ServantProxy
import com.qq.tars.client.ServantProxyConfig
import com.qq.tars.server.core.TarsNativeServer
import example.testapp.*

private class HelloImpl : HelloServant {
    override fun hello(no: Int, name: String) = "$no:$name"
}

suspend fun main() {
    val obj = "TestApp.HelloServer.HelloObj"
    TarsNativeServer.builder().app("TestApp").server("HelloServer")
        .bind("127.0.0.1", 0).shutdownHook(false).servant(obj, HelloImpl())
        .build().start().use { server ->
            val comm = CommunicatorFactory.getInstance().getCommunicator(CommunicatorConfig())
            try {
                val config = ServantProxyConfig("$obj@tcp -h 127.0.0.1 -p ${server.boundPort} -t 5000")
                val proxy = comm.stringToProxy(HelloPrx.PROXY, config)
                try {
                    check(proxy.hello(1, "sync") == "1:sync")
                    check(proxy.promise_hello(2, "future").get() == "2:future")
                    check(proxy.helloAsync(3, "协程") == "3:协程")
                    println("KOTLIN_RPC_OK")
                } finally {
                    (proxy as ServantProxy).destroy()
                }
            } finally {
                comm.shutdown()
            }
        }
}
