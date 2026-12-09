package com.mathbattle.infra.storage;

import com.mathbattle.domain.common.DomainException;
import com.mathbattle.domain.common.ErrorCode;
import com.mathbattle.domain.port.ObjectStoragePort;
import com.mathbattle.domain.user.DefaultIdentityPolicy;
import com.mathbattle.infra.config.MathBattleProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Component
public class RustFsObjectStorageAdapter implements ObjectStoragePort {
    private static final long MAX_AVATAR_BYTES = 2_097_152L;
    private static final Duration PRESIGN_TTL = Duration.ofMinutes(5);
    private static final Duration GET_PRESIGN_TTL = Duration.ofHours(2);
    private static final Map<String, String> ALLOWED_MIME_EXT = Map.of(
            "image/jpeg", "jpg",
            "image/jpg", "jpg",
            "image/png", "png",
            "image/webp", "webp"
    );

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final MathBattleProperties props;

    public RustFsObjectStorageAdapter(S3Client s3Client, S3Presigner s3Presigner, MathBattleProperties props) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.props = props;
    }

    @Override
    public AvatarPresign createAvatarUploadPresign(long userId, String contentType, long contentLengthBytes) {
        if (contentType == null || !ALLOWED_MIME_EXT.containsKey(contentType.trim().toLowerCase())) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "仅支持 image/jpeg, image/png, image/webp 格式头像");
        }
        if (contentLengthBytes <= 0 || contentLengthBytes > MAX_AVATAR_BYTES) {
            throw new DomainException(ErrorCode.BAD_REQUEST, "头像文件大小必须在 1B ~ 2MB 之间");
        }
        String normalizedMime = contentType.trim().toLowerCase();
        String ext = ALLOWED_MIME_EXT.get(normalizedMime);
        String objectKey = "avatars/" + userId + "/" + UUID.randomUUID().toString().replace("-", "") + "." + ext;

        PutObjectRequest putReq = PutObjectRequest.builder()
                .bucket(props.rustfs().bucket())
                .key(objectKey)
                .contentType(normalizedMime)
                .contentLength(contentLengthBytes)
                .build();

        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(PRESIGN_TTL)
                .putObjectRequest(putReq)
                .build();

        String uploadUrl = s3Presigner.presignPutObject(presignRequest).url().toString();
        return new AvatarPresign(uploadUrl, objectKey, resolveObjectUrl(objectKey), PRESIGN_TTL.toSeconds());
    }

    @Override
    public String resolveObjectUrl(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return "";
        }
        String trimmed = objectKey.trim();
        if (DefaultIdentityPolicy.isPresetAvatarKey(trimmed)) {
            return DefaultIdentityPolicy.toClientAvatarPath(trimmed);
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        String cleanKey = trimmed.startsWith("/") ? trimmed.substring(1) : trimmed;
        GetObjectRequest getReq = GetObjectRequest.builder()
                .bucket(props.rustfs().bucket())
                .key(cleanKey)
                .build();
        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(GET_PRESIGN_TTL)
                .getObjectRequest(getReq)
                .build();
        return s3Presigner.presignGetObject(presignRequest).url().toString();
    }

    @Override
    public ModelMetadata getLatestModelMetadata() {
        var m = props.model();
        return new ModelMetadata(
                resolveObjectUrl(m.objectKey()),
                m.filename(),
                m.version(),
                m.sha256(),
                m.labelMapVersion(),
                m.sizeBytes()
        );
    }

    public void uploadLocalFile(String objectKey, Path localFile, String contentType) {
        PutObjectRequest req = PutObjectRequest.builder()
                .bucket(props.rustfs().bucket())
                .key(objectKey)
                .contentType(contentType)
                .build();
        s3Client.putObject(req, RequestBody.fromFile(localFile));
    }
}
