package com.udunus.dexplus.hooks;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class DesktopZip {
    private static final int MAX_ENTRIES = 10_000;
    private static final long MAX_BYTES = 4L << 30;

    private DesktopZip() {}

    static File extract(File archive, File desktop) throws IOException {
        if (!desktop.equals(archive.getParentFile()) || !archive.isFile()
                || Files.isSymbolicLink(archive.toPath())) {
            throw new IOException("Invalid desktop archive");
        }
        String name = archive.getName();
        String base = name.substring(0, name.lastIndexOf('.')).trim();
        if (base.isEmpty() || base.startsWith(".")) base = "Extracted";

        // The desktop ignores dotfiles. Publish the folder only after all entries pass.
        Path staging = Files.createTempDirectory(desktop.toPath(), ".dexplus-unzip-");
        try {
            try (ZipFile zip = new ZipFile(archive)) {
                unpack(zip, staging.toRealPath());
            }
            for (int i = 1; i <= 1000; i++) {
                File target = new File(desktop, i == 1 ? base : base + " (" + i + ")");
                try {
                    return Files.move(staging, target.toPath()).toFile();
                } catch (FileAlreadyExistsException taken) {
                    // Never merge into an existing folder.
                }
            }
            throw new IOException("No available folder name");
        } finally {
            if (Files.exists(staging)) DesktopFileOps.deleteRecursive(staging.toFile());
        }
    }

    private static void unpack(ZipFile zip, Path root) throws IOException {
        if (zip.size() > MAX_ENTRIES) throw new IOException("Too many ZIP entries");
        byte[] buffer = new byte[64 * 1024];
        long remaining = MAX_BYTES;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName().replace('\\', '/');
            Path output = root.resolve(name);
            if (name.isEmpty() || name.startsWith("/") || name.matches("^[A-Za-z]:.*")
                    || output.getNameCount() - root.getNameCount() > 64
                    || !output.equals(output.normalize()) || !output.startsWith(root)) {
                throw new IOException("Invalid ZIP path");
            }
            Path directory = name.endsWith("/") ? output : output.getParent();
            Files.createDirectories(directory);
            if (!directory.toRealPath().startsWith(root)) throw new IOException("Invalid ZIP directory");
            if (name.endsWith("/")) continue;

            if (entry.getSize() > remaining) throw new IOException("ZIP too large");
            CRC32 crc = new CRC32();
            long size = 0;
            try (InputStream in = zip.getInputStream(entry);
                 OutputStream out = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    remaining -= count;
                    if (remaining < 0) throw new IOException("ZIP too large");
                    out.write(buffer, 0, count);
                    crc.update(buffer, 0, count);
                    size += count;
                }
            }
            if (size != entry.getSize() || crc.getValue() != entry.getCrc()) {
                throw new IOException("Corrupt ZIP entry");
            }
        }
    }
}
