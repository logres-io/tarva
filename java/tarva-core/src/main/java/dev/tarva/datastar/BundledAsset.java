package dev.tarva.datastar;

import dev.tarva.ValueBased;

@ValueBased
record BundledAsset(byte[] bytes, String contentType, String etag, String version) {}
