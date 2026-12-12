package io.belac.larajava.aws;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.http.Method;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AwsSigV4Test {

  @Test
  void signsHeadersAndPresignsUrlsDeterministically() {
    AwsCredentials creds =
        new AwsCredentials("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", null, "us-east-1");
    Instant now = Instant.parse("2013-05-24T00:00:00Z");

    // Official AWS S3 GET test vector (test.txt, empty payload)
    Map<String, String> signed = AwsSigV4.signHeaders(
        Method.GET,
        URI.create("https://examplebucket.s3.amazonaws.com/test.txt"),
        Map.of("Range", "bytes=0-9"),
        new byte[0],
        creds,
        "s3",
        now);

    assertThat(signed.get("X-Amz-Date")).isEqualTo("20130524T000000Z");
    assertThat(signed.get("X-Amz-Content-Sha256"))
        .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    assertThat(signed.get("Authorization"))
        .isEqualTo(
            "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request, "
                + "SignedHeaders=host;range;x-amz-content-sha256;x-amz-date, "
                + "Signature=f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41");

    // Official AWS S3 presigned URL test vector (test.txt, 86400s)
    String presigned = AwsSigV4.presignUrl(
        Method.GET,
        URI.create("https://examplebucket.s3.amazonaws.com/test.txt"),
        Duration.ofSeconds(86400),
        creds,
        "s3",
        now,
        null);
    assertThat(presigned)
        .contains("X-Amz-Algorithm=AWS4-HMAC-SHA256")
        .contains("X-Amz-Expires=86400")
        .contains("X-Amz-Signature=aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404");
  }
}
