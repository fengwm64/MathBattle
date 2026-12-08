package com.mathbattle.domain.port;

public interface ObjectStoragePort {

    record AvatarPresign(String uploadUrl, String objectKey, String publicUrl, long expiresInSec) {
    }

    record ModelMetadata(String url, String filename, String version, String sha256, String labelMapVersion, long sizeBytes) {
    }

    AvatarPresign createAvatarUploadPresign(long userId, String contentType, long contentLengthBytes);

    String resolveObjectUrl(String objectKey);

    ModelMetadata getLatestModelMetadata();
}
