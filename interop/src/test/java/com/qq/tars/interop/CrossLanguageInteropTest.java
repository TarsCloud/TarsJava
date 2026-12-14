/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016 THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package com.qq.tars.interop;

import org.junit.Assume;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Full 4x4 = 16 cross-language Tars RPC interoperability test suite across
 * Java (TarsJava), Rust (TarsRust), Go (TarsGo), and C++ (TarsCpp).
 */
public class CrossLanguageInteropTest {

    private static final class ServerHandle implements AutoCloseable {
        final String name;
        final int port;
        final Process process;
        final Path logFile;

        ServerHandle(String name, int port, Process process, Path logFile) {
            this.name = name;
            this.port = port;
            this.process = process;
            this.logFile = logFile;
        }

        @Override
        public void close() {
            if (process.isAlive()) {
                process.destroy();
                try {
                    if (!process.waitFor(3, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(2, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    process.destroyForcibly();
                }
            }
            System.out.println("[interop] stopped " + name + " server (port=" + port + ")");
        }
    }

    private static final class ClientRunner {
        final String name;
        final List<String> baseCommand;
        final String okMarker;

        ClientRunner(String name, List<String> baseCommand, String okMarker) {
            this.name = name;
            this.baseCommand = baseCommand;
            this.okMarker = okMarker;
        }
    }

    private static int allocateFreePort() throws IOException {
        try (ServerSocket ss = new ServerSocket()) {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress("127.0.0.1", 0));
            return ss.getLocalPort();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String runChecked(List<String> command, Path workDir, String label, int timeoutSeconds) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workDir != null) {
            pb.directory(workDir.toFile());
        }
        Process p = pb.start();
        ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
        Thread tOut = new Thread(() -> copyStream(p.getInputStream(), stdoutBuf));
        Thread tErr = new Thread(() -> copyStream(p.getErrorStream(), stderrBuf));
        tOut.start();
        tErr.start();

        boolean finished = p.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            tOut.join(1000);
            tErr.join(1000);
            throw new AssertionError(label + " timed out after " + timeoutSeconds + "s\n--- stdout ---\n"
                    + stdoutBuf.toString(StandardCharsets.UTF_8) + "\n--- stderr ---\n"
                    + stderrBuf.toString(StandardCharsets.UTF_8));
        }
        tOut.join(2000);
        tErr.join(2000);
        String stdout = stdoutBuf.toString(StandardCharsets.UTF_8);
        String stderr = stderrBuf.toString(StandardCharsets.UTF_8);
        if (p.exitValue() != 0) {
            throw new AssertionError(label + " failed with exit code " + p.exitValue()
                    + "\n--- stdout ---\n" + stdout + "\n--- stderr ---\n" + stderr);
        }
        return stdout;
    }

    private static void copyStream(InputStream in, ByteArrayOutputStream out) {
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } catch (IOException ignored) {
        }
    }

    private static void waitForPort(ServerHandle handle, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!handle.process.isAlive()) {
                String log = Files.exists(handle.logFile) ? Files.readString(handle.logFile) : "";
                throw new AssertionError(handle.name + " server exited prematurely with code "
                        + handle.process.exitValue() + " before listening on 127.0.0.1:" + handle.port
                        + "\n--- log ---\n" + log);
            }
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", handle.port), 200);
                Thread.sleep(100);
                return;
            } catch (IOException ignored) {
                Thread.sleep(50);
            }
        }
        String log = Files.exists(handle.logFile) ? Files.readString(handle.logFile) : "";
        throw new AssertionError("Timed out waiting for " + handle.name + " server on 127.0.0.1:" + handle.port
                + "\n--- log ---\n" + log);
    }

    private static Path resolveRepoRoot() {
        String prop = System.getProperty("tars.repo.root");
        if (prop != null && !prop.isEmpty()) {
            return Path.of(prop).toAbsolutePath();
        }
        Path cwd = Path.of("").toAbsolutePath();
        if (Files.isRegularFile(cwd.resolve("settings.gradle.kts"))) {
            return cwd;
        }
        if (cwd.getParent() != null && Files.isRegularFile(cwd.getParent().resolve("settings.gradle.kts"))) {
            return cwd.getParent();
        }
        return cwd;
    }

    private static Path resolveTarscBinary(Path repoRoot) {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String osPart = os.contains("mac") || os.contains("darwin") ? "darwin" : (os.contains("win") ? "windows" : "linux");
        String archPart = (arch.equals("aarch64") || arch.equals("arm64")) ? "arm64" : "amd64";
        String binName = osPart.equals("windows") ? "tarsc.exe" : "tarsc";
        Path candidate = repoRoot.resolve("tools/tarsc-bin/" + osPart + "-" + archPart + "/" + binName);
        if (Files.isRegularFile(candidate)) {
            candidate.toFile().setExecutable(true);
            return candidate;
        }
        return null;
    }

    private static Path findExistingDir(List<Path> candidates, String sentinelRelPath) {
        for (Path p : candidates) {
            if (p != null && Files.exists(p.resolve(sentinelRelPath))) {
                return p.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    private static Path resolveTarsGoDir(Path repoRoot) {
        List<Path> candidates = new ArrayList<>();
        String env = System.getenv("TARSGO_DIR");
        if (env != null && !env.isEmpty()) {
            candidates.add(Path.of(env));
        }
        Path parent = repoRoot.getParent();
        if (parent != null) {
            candidates.add(parent.resolve("TarsGo"));
            candidates.add(parent.resolve("TarsRust/target/interop-deps/TarsGo"));
        }
        return findExistingDir(candidates, "go.mod");
    }

    private static Path resolveTarsCppInstallDir(Path repoRoot) {
        List<Path> candidates = new ArrayList<>();
        String env = System.getenv("TARSCPP_INSTALL_DIR");
        if (env != null && !env.isEmpty()) {
            candidates.add(Path.of(env));
        }
        Path parent = repoRoot.getParent();
        if (parent != null) {
            candidates.add(parent.resolve("TarsRust/target/interop-deps/tarscpp-install"));
            candidates.add(parent.resolve("TarsCpp/install"));
        }
        return findExistingDir(candidates, "lib/libtarsservant.a");
    }

    private static Path resolveTarsRustDir(Path repoRoot) {
        List<Path> candidates = new ArrayList<>();
        String env = System.getenv("TARSRUST_DIR");
        if (env != null && !env.isEmpty()) {
            candidates.add(Path.of(env));
        }
        Path parent = repoRoot.getParent();
        if (parent != null) {
            candidates.add(parent.resolve("TarsRust"));
        }
        return findExistingDir(candidates, "examples/interop/Cargo.toml");
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            List<Path> paths = stream.sorted((a, b) -> b.compareTo(a)).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static Path[] buildGoBinaries(Path interopDir, Path goBuildDir, Path binDir, Path tarsGoDir) throws Exception {
        Files.createDirectories(goBuildDir.resolve("server"));
        Files.createDirectories(goBuildDir.resolve("client"));
        Files.copy(interopDir.resolve("go/server/main.go"), goBuildDir.resolve("server/main.go"), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(interopDir.resolve("go/client/main.go"), goBuildDir.resolve("client/main.go"), StandardCopyOption.REPLACE_EXISTING);

        String goMod = "module tars-interop-go\n\n"
                + "go 1.21\n\n"
                + "require github.com/TarsCloud/TarsGo v1.4.6\n\n"
                + "replace github.com/TarsCloud/TarsGo => " + tarsGoDir.toAbsolutePath() + "\n";
        Files.writeString(goBuildDir.resolve("go.mod"), goMod, StandardCharsets.UTF_8);

        Path tarsGoSum = tarsGoDir.resolve("go.sum");
        if (Files.isRegularFile(tarsGoSum)) {
            Files.copy(tarsGoSum, goBuildDir.resolve("go.sum"), StandardCopyOption.REPLACE_EXISTING);
        }

        runChecked(Arrays.asList("go", "mod", "tidy"), goBuildDir, "go mod tidy", 120);

        Path goServerBin = binDir.resolve("interop-go-server");
        Path goClientBin = binDir.resolve("interop-go-client");
        runChecked(Arrays.asList("go", "build", "-o", goServerBin.toString(), "./server"), goBuildDir, "go build server", 120);
        runChecked(Arrays.asList("go", "build", "-o", goClientBin.toString(), "./client"), goBuildDir, "go build client", 120);
        return new Path[]{goServerBin, goClientBin};
    }

    private static Path[] buildCppBinaries(Path interopDir, Path genCppDir, Path binDir, Path tarsCppInstallDir) throws Exception {
        boolean isMac = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac");
        String compiler = isMac ? "clang++" : "c++";
        Path includeDir = tarsCppInstallDir.resolve("include");
        Path libDir = tarsCppInstallDir.resolve("lib");

        Path cppServerBin = binDir.resolve("interop-cpp-server");
        Path cppClientBin = binDir.resolve("interop-cpp-client");

        compileCpp(compiler, isMac, includeDir, genCppDir, libDir, interopDir.resolve("cpp/server.cpp"), cppServerBin, "compile C++ server");
        compileCpp(compiler, isMac, includeDir, genCppDir, libDir, interopDir.resolve("cpp/client.cpp"), cppClientBin, "compile C++ client");
        return new Path[]{cppServerBin, cppClientBin};
    }

    private static void compileCpp(
            String compiler, boolean isMac, Path includeDir, Path genCppDir, Path libDir,
            Path src, Path outBin, String label) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(
                compiler,
                "-std=c++17",
                "-fsigned-char",
                "-Wno-deprecated-declarations",
                "-I" + includeDir,
                "-I" + genCppDir,
                src.toString(),
                "-L" + libDir,
                "-ltarsservant",
                "-ltarsutil"
        ));
        if (isMac) {
            cmd.add("-liconv");
        }
        cmd.addAll(Arrays.asList("-lpthread", "-ldl", "-o", outBin.toString()));
        runChecked(cmd, null, label, 120);
    }

    private static Path[] resolveOrBuildRustBinaries(Path tarsRustDir) throws Exception {
        Path serverBin = tarsRustDir.resolve("target/debug/interop-rust-server");
        Path clientBin = tarsRustDir.resolve("target/debug/interop-rust-client");
        boolean forceRebuild = "1".equals(System.getenv("TARS_REBUILD_RUST"));
        if (forceRebuild || !Files.isExecutable(serverBin) || !Files.isExecutable(clientBin)) {
            System.out.println("[interop] building Rust interop binaries via cargo ...");
            runChecked(Arrays.asList("cargo", "build", "-p", "tars-interop"), tarsRustDir, "cargo build -p tars-interop", 300);
        }
        assertTrue("Rust server binary missing: " + serverBin, Files.isExecutable(serverBin));
        assertTrue("Rust client binary missing: " + clientBin, Files.isExecutable(clientBin));
        return new Path[]{serverBin, clientBin};
    }

    private static Process spawnLogged(List<String> command, Path logFile) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        return pb.start();
    }

    @Test
    public void testFourLanguage16PairRpcMatrix() throws Exception {
        Assume.assumeFalse("Skipping 4x4 cross-language interop because TARS_SKIP_CROSS_LANG=1",
                "1".equals(System.getenv("TARS_SKIP_CROSS_LANG")));

        Path repoRoot = resolveRepoRoot();
        Path interopDir = repoRoot.resolve("interop");
        Path idlPath = interopDir.resolve("idl/interop.tars");
        assertTrue("Missing IDL file: " + idlPath, Files.isRegularFile(idlPath));

        Path tarsGoDir = resolveTarsGoDir(repoRoot);
        Path tarsCppInstallDir = resolveTarsCppInstallDir(repoRoot);
        Path tarsRustDir = resolveTarsRustDir(repoRoot);

        Assume.assumeTrue("TarsGo repo not found (set TARSGO_DIR)", tarsGoDir != null);
        Assume.assumeTrue("TarsCpp install not found (set TARSCPP_INSTALL_DIR)", tarsCppInstallDir != null);
        Assume.assumeTrue("TarsRust repo not found (set TARSRUST_DIR)", tarsRustDir != null);

        System.out.println("[interop] resolved cross-language dependencies:");
        System.out.println("  TarsJava : " + repoRoot);
        System.out.println("  TarsRust : " + tarsRustDir);
        System.out.println("  TarsGo   : " + tarsGoDir);
        System.out.println("  TarsCpp  : " + tarsCppInstallDir);

        Path buildRoot = interopDir.resolve("build/interop-matrix");
        Path genCppDir = buildRoot.resolve("gen/cpp");
        Path goBuildDir = buildRoot.resolve("go");
        Path genGoDir = goBuildDir.resolve("gen");
        Path binDir = buildRoot.resolve("bin");
        Path runtimeDir = buildRoot.resolve("runtime");

        deleteRecursively(buildRoot);
        Files.createDirectories(genCppDir);
        Files.createDirectories(genGoDir);
        Files.createDirectories(binDir);
        Files.createDirectories(runtimeDir);

        // 1. Generate Go and C++ bindings from idl/interop.tars via TarsJava's bundled tarsc
        Path tarscBin = resolveTarscBinary(repoRoot);
        List<String> tarscCmd = new ArrayList<>();
        Path tarscWorkDir = null;
        if (tarscBin != null) {
            tarscCmd.add(tarscBin.toString());
        } else {
            tarscWorkDir = repoRoot.resolve("tools/protoc");
            tarscCmd.addAll(Arrays.asList("go", "run", "./cmd/tarsc"));
        }
        tarscCmd.addAll(Arrays.asList(
                "-o", "go:" + genGoDir,
                "-o", "cpp:" + genCppDir,
                idlPath.toString()
        ));
        System.out.println("[interop] generating Go & C++ bindings via tarsc ...");
        runChecked(tarscCmd, tarscWorkDir, "tarsc codegen (go + cpp)", 60);
        assertTrue("tarsc did not generate interopapp/interop.go", Files.isRegularFile(genGoDir.resolve("interopapp/interop.go")));
        assertTrue("tarsc did not generate interop.h", Files.isRegularFile(genCppDir.resolve("interop.h")));

        // 2. Build Go, C++, and Rust binaries
        System.out.println("[interop] building Go server & client ...");
        Path[] goBins = buildGoBinaries(interopDir, goBuildDir, binDir, tarsGoDir);
        System.out.println("[interop] building C++ server & client ...");
        Path[] cppBins = buildCppBinaries(interopDir, genCppDir, binDir, tarsCppInstallDir);
        System.out.println("[interop] preparing Rust server & client ...");
        Path[] rustBins = resolveOrBuildRustBinaries(tarsRustDir);

        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("java.class.path");

        // 3. Allocate ephemeral ports and launch all 4 servers (Java, Rust, Go, C++)
        int javaPort = allocateFreePort();
        int rustPort = allocateFreePort();
        int goPort = allocateFreePort();
        int goLocalPort = allocateFreePort();
        int cppPort = allocateFreePort();

        List<ServerHandle> servers = new ArrayList<>();
        try {
            // 3a. Java server (supports optional native-image binary via TARS_JAVA_SERVER_BIN)
            Path javaLog = runtimeDir.resolve("java_server.log");
            String javaServerBin = System.getenv("TARS_JAVA_SERVER_BIN");
            List<String> javaServerCmd = (javaServerBin != null && !javaServerBin.isEmpty())
                    ? Arrays.asList(javaServerBin, "127.0.0.1:" + javaPort)
                    : Arrays.asList(javaBin, "-cp", classpath, InteropJavaServer.class.getName(), "127.0.0.1:" + javaPort);
            Process javaProc = spawnLogged(javaServerCmd, javaLog);
            ServerHandle javaServer = new ServerHandle("Java", javaPort, javaProc, javaLog);
            servers.add(javaServer);

            // 3b. Rust server
            Path rustLog = runtimeDir.resolve("rust_server.log");
            Process rustProc = spawnLogged(Arrays.asList(
                    rustBins[0].toString(), "127.0.0.1:" + rustPort
            ), rustLog);
            ServerHandle rustServer = new ServerHandle("Rust", rustPort, rustProc, rustLog);
            servers.add(rustServer);

            // 3c. Go server
            Path goLogsDir = runtimeDir.resolve("go-logs");
            Files.createDirectories(goLogsDir);
            Path goConfPath = runtimeDir.resolve("go_server.conf");
            String goConf = "<tars>\n"
                    + "  <application>\n"
                    + "    <server>\n"
                    + "      app=InteropApp\n"
                    + "      server=InteropServer\n"
                    + "      local=tcp -h 127.0.0.1 -p " + goLocalPort + " -t 10000\n"
                    + "      logpath=" + goLogsDir + "\n"
                    + "      <InteropApp.InteropServer.InteropObjAdapter>\n"
                    + "        allow\n"
                    + "        endpoint=tcp -h 127.0.0.1 -p " + goPort + " -t 60000\n"
                    + "        handlegroup=InteropApp.InteropServer.InteropObjAdapter\n"
                    + "        maxconns=1000\n"
                    + "        protocol=tars\n"
                    + "        queuecap=10000\n"
                    + "        queuetimeout=60000\n"
                    + "        servant=InteropApp.InteropServer.InteropObj\n"
                    + "        shmcap=0\n"
                    + "        shmkey=0\n"
                    + "        threads=4\n"
                    + "      </InteropApp.InteropServer.InteropObjAdapter>\n"
                    + "    </server>\n"
                    + "  </application>\n"
                    + "</tars>\n";
            Files.writeString(goConfPath, goConf, StandardCharsets.UTF_8);
            Path goLog = runtimeDir.resolve("go_server.log");
            Process goProc = spawnLogged(Arrays.asList(
                    goBins[0].toString(), "--config=" + goConfPath
            ), goLog);
            ServerHandle goServer = new ServerHandle("Go", goPort, goProc, goLog);
            servers.add(goServer);

            // 3d. C++ server
            Path cppLogsDir = runtimeDir.resolve("cpp-logs");
            Files.createDirectories(cppLogsDir);
            Path cppConfPath = runtimeDir.resolve("cpp_server.conf");
            String cppConf = "<tars>\n"
                    + "  <application>\n"
                    + "    <client>\n"
                    + "      sync-invoke-timeout=5000\n"
                    + "      sendqueuelimit=100000\n"
                    + "      asyncqueuecap=100000\n"
                    + "      asyncthread=2\n"
                    + "      netthread=1\n"
                    + "      modulename=InteropApp.InteropServer\n"
                    + "    </client>\n"
                    + "    <server>\n"
                    + "      closecout=0\n"
                    + "      app=InteropApp\n"
                    + "      server=InteropServer\n"
                    + "      basepath=" + cppLogsDir + "\n"
                    + "      datapath=" + cppLogsDir + "\n"
                    + "      logpath=" + cppLogsDir + "\n"
                    + "      netthread=2\n"
                    + "      <InteropAdapter>\n"
                    + "        endpoint=tcp -h 127.0.0.1 -p " + cppPort + " -t 60000\n"
                    + "        allow=\n"
                    + "        maxconns=1000\n"
                    + "        threads=4\n"
                    + "        servant=InteropApp.InteropServer.InteropObj\n"
                    + "        queuecap=10000\n"
                    + "        protocol=tars\n"
                    + "      </InteropAdapter>\n"
                    + "    </server>\n"
                    + "  </application>\n"
                    + "</tars>\n";
            Files.writeString(cppConfPath, cppConf, StandardCharsets.UTF_8);
            Path cppLog = runtimeDir.resolve("cpp_server.log");
            Process cppProc = spawnLogged(Arrays.asList(
                    cppBins[0].toString(), "--config=" + cppConfPath
            ), cppLog);
            ServerHandle cppServer = new ServerHandle("C++", cppPort, cppProc, cppLog);
            servers.add(cppServer);

            // Wait for all 4 servers to open their TCP listening sockets
            for (ServerHandle server : servers) {
                waitForPort(server, 15_000L);
            }
            System.out.printf(
                    "[interop] all 4 servers ready: Java=127.0.0.1:%d, Rust=127.0.0.1:%d, Go=127.0.0.1:%d, C++=127.0.0.1:%d%n",
                    javaPort, rustPort, goPort, cppPort);

            // 4. Run ALL 4x4 = 16 cross-language RPC matrix pairs
            String javaClientBin = System.getenv("TARS_JAVA_CLIENT_BIN");
            List<String> javaClientCmd = (javaClientBin != null && !javaClientBin.isEmpty())
                    ? Arrays.asList(javaClientBin)
                    : Arrays.asList(javaBin, "-cp", classpath, InteropJavaClient.class.getName());
            List<ClientRunner> clients = Arrays.asList(
                    new ClientRunner("Java", javaClientCmd, "JAVA_CLIENT_OK"),
                    new ClientRunner("Rust", Arrays.asList(rustBins[1].toString()), "RUST_CLIENT_OK"),
                    new ClientRunner("Go", Arrays.asList(goBins[1].toString()), "GO_CLIENT_OK"),
                    new ClientRunner("C++", Arrays.asList(cppBins[1].toString()), "CPP_CLIENT_OK")
            );

            Map<String, String> results = new LinkedHashMap<>();
            int passed = 0;
            for (ClientRunner client : clients) {
                for (ServerHandle server : servers) {
                    String pair = client.name + " Client -> " + server.name + " Server";
                    String target = "127.0.0.1:" + server.port;
                    List<String> cmd = new ArrayList<>(client.baseCommand);
                    cmd.add(target);
                    System.out.printf("[interop] running [%d/16] %s (%s) ...%n", passed + 1, pair, target);
                    String stdout = runChecked(cmd, null, pair, 30);
                    assertTrue(pair + " missing marker '" + client.okMarker + "'; stdout:\n" + stdout,
                            stdout.contains(client.okMarker));
                    passed++;
                    results.put(pair, "PASS");
                    System.out.printf("[interop] PASS [%d/16] %s%n", passed, pair);
                }
            }

            assertEquals("Expected all 16 cross-language pairs to pass", 16, passed);
            System.out.println("[interop] ====================================================");
            System.out.println("[interop] ALL 16/16 (4x4) CROSS-LANGUAGE INTEROP PAIRS PASSED!");
            System.out.println("[interop] ====================================================");
        } finally {
            for (int i = servers.size() - 1; i >= 0; i--) {
                servers.get(i).close();
            }
        }
    }
}
