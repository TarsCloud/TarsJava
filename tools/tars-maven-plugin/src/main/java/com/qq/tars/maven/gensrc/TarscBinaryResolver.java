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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Resolves the pre-compiled {@code tarsc} (Tars IDL compiler) native binary embedded in the
 * {@code tars-maven-plugin} classpath, extracting it to a local cache directory with executable permissions.
 */
public final class TarscBinaryResolver {

    private TarscBinaryResolver() {
    }

    /**
     * Resolve the executable {@code tarsc} binary path.
     *
     * @param customPath optional explicit override path (may be {@code null} or blank)
     * @return path to an executable {@code tarsc} binary
     * @throws IOException if the binary cannot be found or extracted
     */
    public static Path resolve(String customPath) throws IOException {
        if (customPath != null && !customPath.trim().isEmpty()) {
            Path explicit = Paths.get(customPath.trim());
            if (!Files.isRegularFile(explicit)) {
                throw new IOException("Configured tarscPath does not exist: " + explicit.toAbsolutePath());
            }
            if (!Files.isExecutable(explicit)) {
                ensureExecutable(explicit);
            }
            return explicit.toAbsolutePath();
        }

        String os = detectOs();
        String arch = detectArch();
        String binName = "windows".equals(os) ? "tarsc.exe" : "tarsc";
        String resourcePath = "/bin/" + os + "-" + arch + "/" + binName;

        byte[] binaryBytes;
        try (InputStream in = TarscBinaryResolver.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Embedded tarsc binary not found in plugin classpath for platform "
                        + os + "-" + arch + " (expected resource " + resourcePath + "). "
                        + "You can rebuild binaries with tools/protoc/build.sh or configure <tarscPath>.");
            }
            binaryBytes = in.readAllBytes();
        }

        String hash = shortSha256(binaryBytes);
        Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"),
                "tars-maven-plugin", "tarsc-" + os + "-" + arch + "-" + hash);
        Files.createDirectories(cacheDir);

        Path target = cacheDir.resolve(binName);
        if (!Files.isRegularFile(target) || Files.size(target) != binaryBytes.length) {
            Path tmp = Files.createTempFile(cacheDir, "tarsc-", ".tmp");
            try {
                Files.write(tmp, binaryBytes);
                ensureExecutable(tmp);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicEx) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }

        ensureExecutable(target);
        return target.toAbsolutePath();
    }

    static String detectOs() {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (osName.contains("mac") || osName.contains("darwin")) {
            return "darwin";
        }
        if (osName.contains("win")) {
            return "windows";
        }
        if (osName.contains("linux")) {
            return "linux";
        }
        throw new UnsupportedOperationException("Unsupported OS for embedded tarsc binary: " + osName);
    }

    static String detectArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if ("aarch64".equals(arch) || "arm64".equals(arch)) {
            return "arm64";
        }
        if ("x86_64".equals(arch) || "amd64".equals(arch)) {
            return "amd64";
        }
        throw new UnsupportedOperationException("Unsupported CPU architecture for embedded tarsc binary: " + arch);
    }

    private static void ensureExecutable(Path path) {
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE,
                    PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE
            );
            Files.setPosixFilePermissions(path, perms);
        } catch (UnsupportedOperationException | IOException ignored) {
            path.toFile().setExecutable(true, false);
        }
    }

    private static String shortSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", hash[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(data.length);
        }
    }
}
