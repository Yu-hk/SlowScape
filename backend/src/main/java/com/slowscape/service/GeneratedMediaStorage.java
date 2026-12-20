package com.slowscape.service;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** 将供应商临时视频下载到私有 S3 兼容存储；数据库仅保存对象标识，不保存短期签名 URL。 */
@Service
public class GeneratedMediaStorage {
    private static final long MAX_VIDEO_BYTES = 512L * 1024 * 1024;
    private static final Duration PLAYBACK_EXPIRY = Duration.ofMinutes(30);

    private final boolean enabled;
    private final boolean createBucket;
    private final String bucket;
    private final List<String> allowedHosts;
    private final S3Client client;
    private final S3Presigner presigner;
    private final HttpClient downloader;
    private volatile boolean bucketReady;
    private long readinessCheckedAt;
    private boolean readiness;
    private final java.util.concurrent.ScheduledExecutorService deadlines = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();

    public GeneratedMediaStorage(
            @Value("${slowscape.media.enabled:false}") boolean enabled,
            @Value("${slowscape.media.s3.endpoint:}") String endpoint,
            @Value("${slowscape.media.s3.public-endpoint:}") String publicEndpoint,
            @Value("${slowscape.media.s3.region:us-east-1}") String region,
            @Value("${slowscape.media.s3.bucket:slowscape-generated}") String bucket,
            @Value("${slowscape.media.s3.access-key:}") String accessKey,
            @Value("${slowscape.media.s3.secret-key:}") String secretKey,
            @Value("${slowscape.media.s3.create-bucket:false}") boolean createBucket,
            @Value("${slowscape.media.allowed-hosts:}") String allowedHosts) {
        this.enabled = enabled;
        this.createBucket = createBucket;
        this.bucket = bucket;
        this.allowedHosts = Arrays.stream(allowedHosts.split(","))
                .map(String::trim).map(s -> s.toLowerCase(Locale.ROOT)).filter(s -> !s.isBlank()).toList();
        this.downloader = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        if (!enabled) {
            this.client = null;
            this.presigner = null;
            return;
        }
        if (endpoint.isBlank() || bucket.isBlank() || accessKey.isBlank() || secretKey.isBlank()
                || this.allowedHosts.isEmpty())
            throw new IllegalArgumentException("启用生成视频归档需配置 S3 端点、桶、凭据和供应商媒体域名白名单");

        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        var s3Config = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        var awsRegion = Region.of(region);
        this.client = S3Client.builder().region(awsRegion).credentialsProvider(credentials)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMinutes(5)).apiCallAttemptTimeout(Duration.ofMinutes(2)))
                .httpClientBuilder(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(30)).connectionTimeout(Duration.ofSeconds(10)))
                .endpointOverride(URI.create(endpoint)).serviceConfiguration(s3Config).build();
        this.presigner = S3Presigner.builder().region(awsRegion).credentialsProvider(credentials)
                .endpointOverride(URI.create(publicEndpoint.isBlank() ? endpoint : publicEndpoint))
                .serviceConfiguration(s3Config).build();
    }

    public String objectReference(String videoId) { return "s3://" + bucket + "/generated/" + videoId + ".mp4"; }

    public boolean isConfigured() { return enabled && client != null && presigner != null; }
    /** Short, cached read-only readiness probe. Does not submit a provider job. */
    public synchronized boolean isReady() {
        if (!isConfigured()) return false;
        if (System.currentTimeMillis()-readinessCheckedAt < 10000) return readiness;
        try { ensureBucket(); client.headBucket(HeadBucketRequest.builder().bucket(bucket)
                .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(3)).apiCallAttemptTimeout(Duration.ofSeconds(2))).build()); readiness=true; }
        catch (RuntimeException unavailable) { readiness=false; }
        readinessCheckedAt=System.currentTimeMillis(); return readiness;
    }

    /** 只接受白名单 HTTPS 公网主机，禁用重定向，限制大小并校验 MP4 头。 */
    public String archive(String videoId, String providerUrl) throws IOException, InterruptedException {
        if (!enabled) throw new IllegalStateException("生成视频归档未配置，不能保存临时供应商 URL");
        URI source = validateSource(providerUrl);
        Path temp = Files.createTempFile("slowscape-video-", ".mp4");
        try {
            HttpRequest request = HttpRequest.newBuilder(source).timeout(Duration.ofMinutes(5)).GET().build();
            HttpResponse<InputStream> response = downloader.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                if (response.statusCode() != 200)
                    throw new IOException("供应商视频下载失败，HTTP " + response.statusCode());
                long length = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                if (length > MAX_VIDEO_BYTES) throw new IOException("供应商视频超过大小限制");
                var deadline = deadlines.schedule(() -> { try { input.close(); } catch(IOException ignored) {} },5,java.util.concurrent.TimeUnit.MINUTES);
                try { copyBounded(input, temp); } finally { deadline.cancel(false); }
            }
            byte[] header;
            try (InputStream input = Files.newInputStream(temp)) { header = input.readNBytes(12); }
            if (header.length < 12 || header[4] != 'f' || header[5] != 't'
                    || header[6] != 'y' || header[7] != 'p')
                throw new IOException("供应商返回的文件不是 MP4 视频");

            ensureBucket();
            String key = "generated/" + videoId + ".mp4";
            try {
                client.putObject(PutObjectRequest.builder().bucket(bucket).key(key)
                        .contentType("video/mp4").build(), RequestBody.fromFile(temp));
            } catch (RuntimeException uploadError) {
                try { client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build()); }
                catch (RuntimeException cleanupError) { uploadError.addSuppressed(cleanupError); }
                throw uploadError;
            }
            return "s3://" + bucket + "/" + key;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public String playbackUrl(String stored) {
        if (stored == null || !stored.startsWith("s3://")) return stored;
        String key = keyOf(stored);
        GetObjectRequest request = GetObjectRequest.builder().bucket(bucket).key(key).build();
        return presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(PLAYBACK_EXPIRY).getObjectRequest(request).build()).url().toString();
    }

    public void delete(String stored) {
        if (stored != null && stored.startsWith("s3://"))
            client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(keyOf(stored)).build());
    }

    private String keyOf(String stored) {
        String prefix = "s3://" + bucket + "/";
        if (!enabled || !stored.startsWith(prefix))
            throw new IllegalArgumentException("媒体对象不属于当前存储桶");
        return stored.substring(prefix.length());
    }

    private URI validateSource(String url) throws IOException {
        URI uri;
        try { uri = URI.create(url); }
        catch (Exception e) { throw new IOException("供应商视频地址无效", e); }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean allowed = allowedHosts.stream().anyMatch(suffix ->
                host.equals(suffix) || host.endsWith("." + suffix));
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                || uri.getPort() != -1 || !allowed)
            throw new IOException("供应商视频地址不在允许的 HTTPS 域名内");
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                    || address.isLinkLocalAddress() || address.isMulticastAddress())
                throw new IOException("供应商视频地址解析到非公网地址");
        }
        return uri;
    }

    private static void copyBounded(InputStream input, Path target) throws IOException {
        try (OutputStream output = Files.newOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_VIDEO_BYTES) throw new IOException("供应商视频超过大小限制");
                output.write(buffer, 0, count);
            }
        }
    }

    private synchronized void ensureBucket() {
        if (bucketReady) return;
        try {
            client.headBucket(HeadBucketRequest.builder().bucket(bucket).overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(3))).build());
        } catch (S3Exception missing) {
            if (!createBucket || missing.statusCode() != 404) throw missing;
            client.createBucket(CreateBucketRequest.builder().bucket(bucket).overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(3))).build());
        }
        bucketReady = true;
    }

    @PreDestroy
    public void close() {
        deadlines.shutdownNow();
        if (presigner != null) presigner.close();
        if (client != null) client.close();
    }
}
