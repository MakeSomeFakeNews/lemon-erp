package com.lemon.erp.framework.file;

import java.io.IOException;
import java.io.InputStream;

/**
 * 一个存储位置（本地目录或对象存储的桶）的基本读写，键为存储内的相对路径（用 / 分隔）。
 * 实现：{@link LocalFileStore}（本地磁盘）、{@link S3FileStore}（S3 兼容对象存储）。业务代码通过 {@link FileStorageService} 使用
 */
public interface FileStore {

    /** 保存文件，已存在时覆盖 */
    void put(String key, InputStream in, long size, String contentType) throws IOException;

    /** 读取文件，不存在时返回 null；调用方负责关闭 */
    StoredObject get(String key) throws IOException;

    boolean exists(String key) throws IOException;

    /** 删除文件，不存在时忽略 */
    void delete(String key) throws IOException;

    /** 在同一存储内复制 */
    void copy(String source, String target) throws IOException;

    /**
     * 读取到的文件
     *
     * @param size 字节数，未知时为 -1
     */
    record StoredObject(InputStream in, long size) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
