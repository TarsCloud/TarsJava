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
package com.qq.tars.maven.gensrc;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Maven goal {@code tars:tars2java} — compiles {@code .tars} IDL files into Java sources
 * by executing the embedded pre-compiled {@code tarsc} (protoc) binary.
 */
@Mojo(name = "tars2java", threadSafe = true)
public class Tars2JavaMojo extends AbstractMojo {

    @Parameter(required = true)
    private Tars2JavaConfig tars2JavaConfig;

    public Tars2JavaConfig getTars2JavaConfig() {
        return tars2JavaConfig;
    }

    public void setTars2JavaConfig(Tars2JavaConfig tars2JavaConfig) {
        this.tars2JavaConfig = tars2JavaConfig;
    }

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (tars2JavaConfig == null) {
            throw new MojoExecutionException("Configuration <tars2JavaConfig> is required.");
        }

        if (tars2JavaConfig.tarsFiles == null || tars2JavaConfig.tarsFiles.length == 0) {
            getLog().error("configuration tarsFiles is missing...");
            throw new MojoExecutionException("Configuration <tarsFiles> must specify at least one .tars file.");
        }

        if (tars2JavaConfig.srcPath == null || tars2JavaConfig.srcPath.trim().isEmpty()) {
            throw new MojoExecutionException("Configuration <srcPath> must not be empty.");
        }

        File outDir = new File(tars2JavaConfig.srcPath);
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new MojoExecutionException("Failed to create output directory: " + outDir.getAbsolutePath());
        }

        Path tarscBinary;
        try {
            tarscBinary = TarscBinaryResolver.resolve(tars2JavaConfig.tarscPath);
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to resolve embedded tarsc binary: " + e.getMessage(), e);
        }

        List<String> command = buildCommand(tarscBinary);
        getLog().info("Executing tarsc compiler: " + String.join(" ", command));

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);

        StringBuilder output = new StringBuilder();
        int exitCode;
        try {
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append(System.lineSeparator());
                    if (!line.trim().isEmpty()) {
                        getLog().info("[tarsc] " + line);
                    }
                }
            }
            exitCode = process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MojoExecutionException("Interrupted while running tarsc compiler", e);
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to execute tarsc binary: " + tarscBinary, e);
        }

        if (exitCode != 0) {
            throw new MojoExecutionException(
                    "tarsc exited with non-zero code " + exitCode + System.lineSeparator() + output);
        }
    }

    List<String> buildCommand(Path tarscBinary) {
        List<String> cmd = new ArrayList<>();
        cmd.add(tarscBinary.toString());
        cmd.add("--no-color");
        if (tars2JavaConfig.verbose) {
            cmd.add("-v");
        }

        String prefix = tars2JavaConfig.packagePrefixName != null ? tars2JavaConfig.packagePrefixName.trim() : "";
        if (!prefix.isEmpty()) {
            cmd.add("--java-package-prefix=" + prefix);
        }

        cmd.add("--java-mode=" + (tars2JavaConfig.servant ? "servant" : "client"));
        cmd.add("-o");
        cmd.add("java:" + tars2JavaConfig.srcPath);

        Set<String> includeDirs = new LinkedHashSet<>();
        if (tars2JavaConfig.includePaths != null) {
            for (String inc : tars2JavaConfig.includePaths) {
                if (inc != null && !inc.trim().isEmpty()) {
                    includeDirs.add(inc.trim());
                }
            }
        }
        // Automatically include parent directories of all configured tarsFiles so sibling #include works seamlessly
        for (String tarsFile : tars2JavaConfig.tarsFiles) {
            if (tarsFile != null && !tarsFile.trim().isEmpty()) {
                File parent = new File(tarsFile.trim()).getAbsoluteFile().getParentFile();
                if (parent != null) {
                    includeDirs.add(parent.getAbsolutePath());
                }
            }
        }
        for (String inc : includeDirs) {
            cmd.add("-I");
            cmd.add(inc);
        }

        for (String tarsFile : tars2JavaConfig.tarsFiles) {
            if (tarsFile != null && !tarsFile.trim().isEmpty()) {
                cmd.add(tarsFile.trim());
            }
        }
        return cmd;
    }
}
