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
package com.qq.tars.maven;

import com.qq.tars.maven.gensrc.Tars2JavaConfig;
import com.qq.tars.maven.gensrc.Tars2JavaMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

public class Tars2JavaMojoTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void testGenerateStructCacheVarNameWithEmbeddedTarsc() throws Exception {
        URL res = getClass().getClassLoader().getResource("StructCacheVarName.tars");
        assertNotNull("StructCacheVarName.tars test resource should exist", res);

        File outDir = tempFolder.newFolder("gen-struct");
        Tars2JavaConfig config = new Tars2JavaConfig();
        config.setSrcPath(outDir.getAbsolutePath());
        config.setPackagePrefixName("com.qq.tars.maven.plugin.");
        config.setServant(false);
        config.setTarsFiles(new String[]{new File(res.toURI()).getAbsolutePath()});

        Tars2JavaMojo mojo = new Tars2JavaMojo();
        mojo.setTars2JavaConfig(config);
        mojo.execute();

        Path pkgDir = outDir.toPath().resolve("com/qq/tars/maven/plugin/test");
        Path req1 = pkgDir.resolve("CacheVarRequest.java");
        Path req2 = pkgDir.resolve("CacheVarRequest2.java");
        assertTrue("CacheVarRequest.java should be generated", Files.isRegularFile(req1));
        assertTrue("CacheVarRequest2.java should be generated", Files.isRegularFile(req2));

        String content = Files.readString(req1, StandardCharsets.UTF_8);
        assertTrue(content.contains("package com.qq.tars.maven.plugin.test;"));
        assertTrue(content.contains("@TarsStruct"));
        assertTrue(content.contains("public java.util.Map<String, String> testMap = null;"));
        assertTrue(content.contains("public byte[] token = null;"));
        assertFalse("must not reference Thrift EncodingUtils", content.contains("EncodingUtils"));

        compileGeneratedSourcesIfApiJarAvailable(outDir.toPath());
    }

    @Test
    public void testGenerateServantAndClientModesAndCompileAllCoreTarsFiles() throws Exception {
        Path repoRoot = Paths.get("").toAbsolutePath().resolve("../..").normalize();
        Path coreRes = repoRoot.resolve("core/src/main/resources");
        Path protocTest = repoRoot.resolve("tools/protoc/test");
        Path quickstartHello = repoRoot.resolve("examples/quickstart-server/src/main/resources/hello.tars");

        if (!Files.isDirectory(coreRes)) {
            return;
        }

        // 1. Client mode on core .tars files (including #include "EndpointF.tars" in QueryF.tars)
        File clientOut = tempFolder.newFolder("gen-client");
        Tars2JavaConfig clientCfg = new Tars2JavaConfig();
        clientCfg.setSrcPath(clientOut.getAbsolutePath());
        clientCfg.setPackagePrefixName("com.qq.tars.generated.client.");
        clientCfg.setServant(false);
        clientCfg.setTarsFiles(new String[]{
                coreRes.resolve("EndpointF.tars").toString(),
                coreRes.resolve("QueryF.tars").toString(),
                coreRes.resolve("StatF.tars").toString(),
                coreRes.resolve("ConfigF.tars").toString(),
                coreRes.resolve("AdminF.tars").toString(),
                coreRes.resolve("LogF.tars").toString(),
                protocTest.resolve("example.tars").toString(),
                protocTest.resolve("big.tars").toString(),
                quickstartHello.toString()
        });

        Tars2JavaMojo clientMojo = new Tars2JavaMojo();
        clientMojo.setTars2JavaConfig(clientCfg);
        clientMojo.execute();

        Path tarsPkg = clientOut.toPath().resolve("com/qq/tars/generated/client/tars");
        assertTrue(Files.isRegularFile(tarsPkg.resolve("EndpointF.java")));
        assertTrue(Files.isRegularFile(tarsPkg.resolve("QueryFPrx.java")));
        assertTrue(Files.isRegularFile(tarsPkg.resolve("QueryFPrxCallback.java")));
        assertFalse("Servant must not be emitted when servant=false",
                Files.exists(tarsPkg.resolve("QueryFServant.java")));

        Path testPkg = clientOut.toPath().resolve("com/qq/tars/generated/client/test");
        assertTrue(Files.isRegularFile(testPkg.resolve("Status.java")));
        assertTrue(Files.isRegularFile(testPkg.resolve("TestConst.java")));
        assertTrue(Files.isRegularFile(testPkg.resolve("UserInfo.java")));
        assertTrue(Files.isRegularFile(testPkg.resolve("UserServicePrx.java")));
        assertTrue(Files.isRegularFile(testPkg.resolve("UserServicePrxCallback.java")));

        compileGeneratedSourcesIfApiJarAvailable(clientOut.toPath());

        // 2. Servant mode
        File servantOut = tempFolder.newFolder("gen-servant");
        Tars2JavaConfig servantCfg = new Tars2JavaConfig();
        servantCfg.setSrcPath(servantOut.getAbsolutePath());
        servantCfg.setPackagePrefixName("com.qq.tars.generated.server.");
        servantCfg.setServant(true);
        servantCfg.setTarsFiles(new String[]{
                protocTest.resolve("example.tars").toString(),
                protocTest.resolve("big.tars").toString()
        });

        Tars2JavaMojo servantMojo = new Tars2JavaMojo();
        servantMojo.setTars2JavaConfig(servantCfg);
        servantMojo.execute();

        Path sPkg = servantOut.toPath().resolve("com/qq/tars/generated/server/test");
        assertTrue(Files.isRegularFile(sPkg.resolve("UserServiceServant.java")));
        assertFalse("Prx must not be emitted when servant=true",
                Files.exists(sPkg.resolve("UserServicePrx.java")));

        compileGeneratedSourcesIfApiJarAvailable(servantOut.toPath());
    }

    @Test(expected = MojoExecutionException.class)
    public void testMissingTarsFilesThrowsException() throws Exception {
        Tars2JavaConfig config = new Tars2JavaConfig();
        config.setSrcPath(tempFolder.newFolder("empty").getAbsolutePath());
        config.setTarsFiles(new String[0]);

        Tars2JavaMojo mojo = new Tars2JavaMojo();
        mojo.setTars2JavaConfig(config);
        mojo.execute();
    }

    private void compileGeneratedSourcesIfApiJarAvailable(Path srcRoot) throws Exception {
        Path repoRoot = Paths.get("").toAbsolutePath().resolve("../..").normalize();
        Path apiJar = repoRoot.resolve("tars-common-api/build/libs/tars-common-api-2.0.0.jar");
        if (!Files.isRegularFile(apiJar)) {
            return;
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("JDK JavaCompiler must be available", compiler);

        List<File> javaFiles;
        try (Stream<Path> walk = Files.walk(srcRoot)) {
            javaFiles = walk.filter(p -> p.toString().endsWith(".java"))
                    .map(Path::toFile)
                    .collect(Collectors.toList());
        }
        assertFalse("Expected at least one generated .java file", javaFiles.isEmpty());

        File classesDir = tempFolder.newFolder("classes-" + System.nanoTime());
        String cp = apiJar.toAbsolutePath() + File.pathSeparator + System.getProperty("java.class.path");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromFiles(javaFiles);
            List<String> options = new ArrayList<>(Arrays.asList(
                    "-classpath", cp,
                    "-d", classesDir.getAbsolutePath()
            ));
            boolean ok = compiler.getTask(null, fm, diagnostics, options, null, units).call();
            if (!ok) {
                StringBuilder errors = new StringBuilder("Generated Java code failed to compile:\n");
                for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                    errors.append(d).append('\n');
                }
                fail(errors.toString());
            }
        }
    }
}
