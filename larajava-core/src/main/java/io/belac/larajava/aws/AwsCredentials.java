package io.belac.larajava.aws;

import io.belac.larajava.ValueBased;
import io.belac.larajava.config.Config;
import org.jspecify.annotations.Nullable;

/// AWS credentials and region used for Signature Version 4 signing (SES, S3, SQS).
@ValueBased
public record AwsCredentials(
    String accessKeyId,
    String secretAccessKey,
    @Nullable String sessionToken,
    String region) {

  /// Reads `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, and `AWS_REGION`
  /// (default `"us-east-1"`). Returns `null` if access key or secret key is absent.
  public static @Nullable AwsCredentials fromConfig(Config config) {
    String access = config.string("aws.access_key_id", "");
    String secret = config.string("aws.secret_access_key", "");
    if (access.isEmpty() || secret.isEmpty()) {
      return null;
    }
    String token = config.string("aws.session_token", "");
    String region = config.string("aws.region", "us-east-1");
    return new AwsCredentials(access, secret, token.isEmpty() ? null : token, region);
  }

  @Override
  public String toString() {
    return "AwsCredentials[region=" + region + ", accessKeyId=REDACTED]";
  }
}
