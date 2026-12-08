package com.mathbattle.domain.application;

import com.mathbattle.domain.port.ObjectStoragePort;

public final class ModelAssetUseCase {
    private final ObjectStoragePort objectStorage;

    public ModelAssetUseCase(ObjectStoragePort objectStorage) {
        this.objectStorage = objectStorage;
    }

    public ObjectStoragePort.ModelMetadata getLatestModel() {
        return objectStorage.getLatestModelMetadata();
    }
}
