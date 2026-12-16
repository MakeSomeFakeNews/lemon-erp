package com.lemon.erp.framework.file;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;

/**
 * S3 兼容对象存储（AWS SDK v2）：阿里云 OSS、腾讯云 COS、华为云 OBS、七牛 Kodo、MinIO、AWS S3 等。
 * <p>
 * 只在需要时计算 / 校验 CRC 校验和（新版 SDK 默认总是计算，部分国内服务商的 S3 兼容接口不支持）
 */
public class S3FileStore implements FileStore, AutoCloseable {

    static final String DEFAULT_REGION = "us-east-1";
    /** 单次请求（含重试前的每次尝试）的超时：大文件上传、下载留足时间 */
    private static final Duration ATTEMPT_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration CALL_TIMEOUT = Duration.ofMinutes(10);

    private final S3Client client;
    private final String bucket;

    public S3FileStore(StorageConfig config, String secretKey) {
        this.bucket = config.bucket();
        String region = config.region() == null || config.region().isBlank() ? DEFAULT_REGION : config.region();
        this.client = S3Client.builder()
                .endpointOverride(URI.create(config.endpoint()))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(config.accessKey(), secretKey)))
                .forcePathStyle(config.pathStyle())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .overrideConfiguration(o -> o.apiCallTimeout(CALL_TIMEOUT).apiCallAttemptTimeout(ATTEMPT_TIMEOUT))
                .build();
    }

    @Override
    public void put(String key, InputStream in, long size, String contentType) throws IOException {
        try {
            client.putObject(b -> b.bucket(bucket).key(key).contentType(contentType == null ? "application/octet-stream" : contentType),
                    size >= 0 ? RequestBody.fromInputStream(in, size) : RequestBody.fromBytes(in.readAllBytes()));
        } catch (SdkException e) {
            throw io(e);
        }
    }

    @Override
    public StoredObject get(String key) throws IOException {
        try {
            ResponseInputStream<GetObjectResponse> in = client.getObject(b -> b.bucket(bucket).key(key));
            Long length = in.response().contentLength();
            return new StoredObject(in, length == null ? -1 : length);
        } catch (NoSuchKeyException e) {
            return null;
        } catch (SdkException e) {
            throw io(e);
        }
    }

    @Override
    public boolean exists(String key) throws IOException {
        try {
            client.headObject(b -> b.bucket(bucket).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw io(e);
        } catch (SdkException e) {
            throw io(e);
        }
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            client.deleteObject(b -> b.bucket(bucket).key(key));
        } catch (SdkException e) {
            throw io(e);
        }
    }

    @Override
    public void copy(String source, String target) throws IOException {
        try {
            client.copyObject(b -> b.sourceBucket(bucket).sourceKey(source).destinationBucket(bucket).destinationKey(target));
        } catch (SdkException e) {
            throw io(e);
        }
    }

    @Override
    public void close() {
        client.close();
    }

    /** 服务商返回的错误转为 IOException，保留可读的原因（如 AccessDenied、NoSuchBucket） */
    private static IOException io(SdkException e) {
        String message = e instanceof S3Exception s3 && s3.awsErrorDetails() != null && s3.awsErrorDetails().errorCode() != null
                ? s3.awsErrorDetails().errorCode() + ": " + s3.awsErrorDetails().errorMessage()
                : e.getMessage();
        return new IOException(message, e);
    }
}
