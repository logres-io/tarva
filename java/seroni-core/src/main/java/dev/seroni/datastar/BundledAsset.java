package dev.seroni.datastar;

import dev.seroni.ValueBased;

@ValueBased
record BundledAsset(byte[] bytes, String contentType, String etag, String version) {}
