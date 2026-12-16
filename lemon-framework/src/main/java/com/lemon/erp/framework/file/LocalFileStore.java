package com.lemon.erp.framework.file;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 本地磁盘：键为相对根目录的路径，不能跳出根目录
 */
public class LocalFileStore implements FileStore {

    private final Path root;

    public LocalFileStore(Path root) {
        this.root = root;
    }

    /** 键对应的文件；跳出根目录或指向根目录本身时返回 null */
    public Path resolve(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        Path target = root.resolve(key).normalize();
        return target.startsWith(root) && !target.equals(root) ? target : null;
    }

    private Path require(String key) throws IOException {
        Path target = resolve(key);
        if (target == null) {
            throw new IOException("Invalid file path: " + key);
        }
        return target;
    }

    @Override
    public void put(String key, InputStream in, long size, String contentType) throws IOException {
        Path target = require(key);
        Files.createDirectories(target.getParent());
        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public StoredObject get(String key) throws IOException {
        Path file = resolve(key);
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        return new StoredObject(Files.newInputStream(file), Files.size(file));
    }

    @Override
    public boolean exists(String key) {
        Path file = resolve(key);
        return file != null && Files.isRegularFile(file);
    }

    @Override
    public void delete(String key) throws IOException {
        Path file = resolve(key);
        if (file != null) {
            Files.deleteIfExists(file);
        }
    }

    @Override
    public void copy(String source, String target) throws IOException {
        Path from = require(source);
        Path to = require(target);
        Files.createDirectories(to.getParent());
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
    }
}
