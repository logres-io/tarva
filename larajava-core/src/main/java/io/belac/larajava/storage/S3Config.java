package io.belac.larajava.storage;

import io.belac.larajava.ValueBased;
import io.belac.larajava.aws.AwsCredentials;
import io.belac.larajava.config.Config;
import org.jspecify.annotations.Nullable;

/// Configuration for [S3Disk] (compatible with AWS S3, Cloudflare R2, MinIO, DigitalOcean Spaces).
@ValueBased
public record S3Config(
    AwsCredentials credentials,
    String bucket,
    @Nullable String endpoint,
    @Nullable String publicUrl,
    boolean pathStyle) {

  /// Builds [S3Config] from `AWS_*` config variables, or returns `null` when credentials or
  /// `AWS_BUCKET` are absent.
  public static @Nullable S3Config fromConfig(Config config) {
    AwsCredentials creds = AwsCredentials.fromConfig(config);
    String bucket = config.string("aws.bucket", "");
    if (creds == null || bucket.isEmpty()) {
      return null;
    }
    String endpoint = config.string("aws.endpoint", "");
    String publicUrl = config.string("aws.url", "");
    boolean pathStyle = config.bool("aws.use_path_style_endpoint", !endpoint.isEmpty());
    return new S3Config(
        creds,
        bucket,
        endpoint.isEmpty() ? null : endpoint,
        publicUrl.isEmpty() ? null : publicUrl,
        pathStyle);
  }
}
