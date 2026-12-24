package dev.tarva.aws;

import dev.tarva.http.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/// Pure-Java AWS Signature Version 4 request signer and query-string URL presigner (zero third-party
/// dependencies), shared across SES, S3, and future AWS integrations.
public final class AwsSigV4 {

  private static final DateTimeFormatter AMZ_DATE =
      DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
  private static final DateTimeFormatter DATE_STAMP =
      DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
  private static final HexFormat HEX = HexFormat.of();

  private AwsSigV4() {}

  /// Computes AWS SigV4 signed headers for an HTTP request. Returns a map containing the original
  /// headers plus `Host`, `X-Amz-Date`, `X-Amz-Content-Sha256`, optional `X-Amz-Security-Token`,
  /// and `Authorization`.
  public static Map<String, String> signHeaders(
      Method method,
      URI uri,
      Map<String, String> extraHeaders,
      byte[] payload,
      AwsCredentials credentials,
      String service,
      Instant now) {
    return signHeaders(method, uri, extraHeaders, sha256Hex(payload), credentials, service, now);
  }

  /// [#signHeaders(Method, URI, Map, byte[], AwsCredentials, String, Instant)] for a payload whose
  /// SHA-256 hash, in hexadecimal, is already known, such as that of a file.
  public static Map<String, String> signHeaders(
      Method method,
      URI uri,
      Map<String, String> extraHeaders,
      String payloadHash,
      AwsCredentials credentials,
      String service,
      Instant now) {
    String amzDate = AMZ_DATE.format(now);
    String dateStamp = DATE_STAMP.format(now);
    String host = hostHeader(uri);

    TreeMap<String, String> canonicalMap = new TreeMap<>();
    for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
      canonicalMap.put(e.getKey().toLowerCase(Locale.ROOT).strip(), normalizeSpaces(e.getValue()));
    }
    canonicalMap.put("host", host);
    canonicalMap.put("x-amz-date", amzDate);
    canonicalMap.put("x-amz-content-sha256", payloadHash);
    if (credentials.sessionToken() != null && !credentials.sessionToken().isEmpty()) {
      canonicalMap.put("x-amz-security-token", credentials.sessionToken());
    }

    StringBuilder canonicalHeaders = new StringBuilder(128);
    StringBuilder signedHeaders = new StringBuilder(64);
    for (Map.Entry<String, String> e : canonicalMap.entrySet()) {
      if (!signedHeaders.isEmpty()) {
        signedHeaders.append(';');
      }
      signedHeaders.append(e.getKey());
      canonicalHeaders.append(e.getKey()).append(':').append(e.getValue()).append('\n');
    }

    String canonicalRequest =
        method.name()
            + "\n"
            + canonicalUri(uri.getRawPath())
            + "\n"
            + canonicalQuery(uri.getRawQuery())
            + "\n"
            + canonicalHeaders
            + "\n"
            + signedHeaders
            + "\n"
            + payloadHash;

    String scope = dateStamp + "/" + credentials.region() + "/" + service + "/aws4_request";
    String stringToSign =
        "AWS4-HMAC-SHA256\n"
            + amzDate
            + "\n"
            + scope
            + "\n"
            + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

    byte[] signingKey = signingKey(credentials.secretAccessKey(), dateStamp, credentials.region(), service);
    String signature = HEX.formatHex(hmacSha256(signingKey, stringToSign));

    String authorization =
        "AWS4-HMAC-SHA256 Credential="
            + credentials.accessKeyId()
            + "/"
            + scope
            + ", SignedHeaders="
            + signedHeaders
            + ", Signature="
            + signature;

    Map<String, String> out = new LinkedHashMap<>(extraHeaders);
    out.put("X-Amz-Date", amzDate);
    out.put("X-Amz-Content-Sha256", payloadHash);
    if (credentials.sessionToken() != null && !credentials.sessionToken().isEmpty()) {
      out.put("X-Amz-Security-Token", credentials.sessionToken());
    }
    out.put("Authorization", authorization);
    return out;
  }

  /// Generates an AWS SigV4 query-string presigned URL valid for `expiresIn` (e.g. for S3 `GET` or
  /// `PUT` temporary URLs).
  public static String presignUrl(
      Method method,
      URI uri,
      Duration expiresIn,
      AwsCredentials credentials,
      String service,
      Instant now,
      @Nullable String contentType) {
    long expiresSeconds = Math.max(1L, Math.min(604_800L, expiresIn.getSeconds()));
    String amzDate = AMZ_DATE.format(now);
    String dateStamp = DATE_STAMP.format(now);
    String scope = dateStamp + "/" + credentials.region() + "/" + service + "/aws4_request";
    String host = hostHeader(uri);

    TreeMap<String, String> headersToSign = new TreeMap<>();
    headersToSign.put("host", host);
    if (contentType != null && !contentType.isBlank()) {
      headersToSign.put("content-type", contentType.strip());
    }

    StringBuilder canonicalHeaders = new StringBuilder();
    StringBuilder signedHeaders = new StringBuilder();
    for (Map.Entry<String, String> e : headersToSign.entrySet()) {
      if (!signedHeaders.isEmpty()) {
        signedHeaders.append(';');
      }
      signedHeaders.append(e.getKey());
      canonicalHeaders.append(e.getKey()).append(':').append(e.getValue()).append('\n');
    }

    List<String[]> queryParams = new ArrayList<>();
    if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
      for (String pair : uri.getRawQuery().split("&")) {
        if (pair.isEmpty()) {
          continue;
        }
        int eq = pair.indexOf('=');
        String k = eq < 0 ? pair : pair.substring(0, eq);
        String v = eq < 0 ? "" : pair.substring(eq + 1);
        queryParams.add(new String[] {k, v});
      }
    }
    queryParams.add(new String[] {"X-Amz-Algorithm", "AWS4-HMAC-SHA256"});
    queryParams.add(new String[] {"X-Amz-Credential", awsEncode(credentials.accessKeyId() + "/" + scope, true)});
    queryParams.add(new String[] {"X-Amz-Date", amzDate});
    queryParams.add(new String[] {"X-Amz-Expires", Long.toString(expiresSeconds)});
    if (credentials.sessionToken() != null && !credentials.sessionToken().isEmpty()) {
      queryParams.add(new String[] {"X-Amz-Security-Token", awsEncode(credentials.sessionToken(), true)});
    }
    queryParams.add(new String[] {"X-Amz-SignedHeaders", awsEncode(signedHeaders.toString(), true)});

    queryParams.sort(Comparator.<String[], String>comparing(a -> a[0]).thenComparing(a -> a[1]));

    StringBuilder canonicalQuery = new StringBuilder();
    for (int i = 0; i < queryParams.size(); i++) {
      if (i > 0) {
        canonicalQuery.append('&');
      }
      canonicalQuery.append(queryParams.get(i)[0]).append('=').append(queryParams.get(i)[1]);
    }

    String canonicalPath = canonicalUri(uri.getRawPath());
    String canonicalRequest =
        method.name()
            + "\n"
            + canonicalPath
            + "\n"
            + canonicalQuery
            + "\n"
            + canonicalHeaders
            + "\n"
            + signedHeaders
            + "\nUNSIGNED-PAYLOAD";

    String stringToSign =
        "AWS4-HMAC-SHA256\n"
            + amzDate
            + "\n"
            + scope
            + "\n"
            + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

    byte[] signingKey = signingKey(credentials.secretAccessKey(), dateStamp, credentials.region(), service);
    String signature = HEX.formatHex(hmacSha256(signingKey, stringToSign));

    String scheme = uri.getScheme() == null ? "https" : uri.getScheme();
    return scheme + "://" + host + canonicalPath + "?" + canonicalQuery + "&X-Amz-Signature=" + signature;
  }

  public static String sha256Hex(byte[] bytes) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HEX.formatHex(md.digest(bytes));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static byte[] signingKey(String secretKey, String dateStamp, String region, String service) {
    byte[] kDate = hmacSha256(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
    byte[] kRegion = hmacSha256(kDate, region);
    byte[] kService = hmacSha256(kRegion, service);
    return hmacSha256(kService, "aws4_request");
  }

  private static byte[] hmacSha256(byte[] key, String data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }

  private static String hostHeader(URI uri) {
    String host = uri.getHost();
    int port = uri.getPort();
    if (port < 0
        || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80)
        || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443)) {
      return host;
    }
    return host + ":" + port;
  }

  private static String canonicalUri(@Nullable String rawPath) {
    if (rawPath == null || rawPath.isEmpty()) {
      return "/";
    }
    // Preserve already percent-encoded sequences and slashes, encode anything else per AWS RFC 3986
    StringBuilder sb = new StringBuilder(rawPath.length());
    for (int i = 0; i < rawPath.length(); i++) {
      char c = rawPath.charAt(i);
      if (c == '%' && i + 2 < rawPath.length() && isHex(rawPath.charAt(i + 1)) && isHex(rawPath.charAt(i + 2))) {
        sb.append('%')
            .append(Character.toUpperCase(rawPath.charAt(i + 1)))
            .append(Character.toUpperCase(rawPath.charAt(i + 2)));
        i += 2;
      } else if (isUnreserved(c) || c == '/') {
        sb.append(c);
      } else {
        byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        for (byte b : utf8) {
          appendPercent(sb, b);
        }
      }
    }
    return sb.toString();
  }

  private static String canonicalQuery(@Nullable String rawQuery) {
    if (rawQuery == null || rawQuery.isEmpty()) {
      return "";
    }
    List<String[]> pairs = new ArrayList<>();
    for (String pair : rawQuery.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String k = eq < 0 ? pair : pair.substring(0, eq);
      String v = eq < 0 ? "" : pair.substring(eq + 1);
      pairs.add(new String[] {normalizeQueryPart(k), normalizeQueryPart(v)});
    }
    pairs.sort(Comparator.<String[], String>comparing(a -> a[0]).thenComparing(a -> a[1]));
    StringBuilder sb = new StringBuilder(rawQuery.length());
    for (int i = 0; i < pairs.size(); i++) {
      if (i > 0) {
        sb.append('&');
      }
      sb.append(pairs.get(i)[0]).append('=').append(pairs.get(i)[1]);
    }
    return sb.toString();
  }

  private static String normalizeQueryPart(String raw) {
    StringBuilder sb = new StringBuilder(raw.length());
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '%' && i + 2 < raw.length() && isHex(raw.charAt(i + 1)) && isHex(raw.charAt(i + 2))) {
        sb.append('%')
            .append(Character.toUpperCase(raw.charAt(i + 1)))
            .append(Character.toUpperCase(raw.charAt(i + 2)));
        i += 2;
      } else if (isUnreserved(c)) {
        sb.append(c);
      } else {
        byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        for (byte b : utf8) {
          appendPercent(sb, b);
        }
      }
    }
    return sb.toString();
  }

  public static String awsEncode(String input, boolean encodeSlash) {
    byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
    StringBuilder sb = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) {
      char c = (char) (b & 0xFF);
      if (isUnreserved(c) || (!encodeSlash && c == '/')) {
        sb.append(c);
      } else {
        appendPercent(sb, b);
      }
    }
    return sb.toString();
  }

  private static void appendPercent(StringBuilder sb, byte b) {
    int v = b & 0xFF;
    sb.append('%');
    sb.append(Character.toUpperCase(Character.forDigit((v >>> 4) & 0xF, 16)));
    sb.append(Character.toUpperCase(Character.forDigit(v & 0xF, 16)));
  }

  private static boolean isUnreserved(char c) {
    return (c >= 'A' && c <= 'Z')
        || (c >= 'a' && c <= 'z')
        || (c >= '0' && c <= '9')
        || c == '-'
        || c == '_'
        || c == '.'
        || c == '~';
  }

  private static boolean isHex(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
  }

  private static String normalizeSpaces(String value) {
    String trimmed = value.strip();
    StringBuilder sb = new StringBuilder(trimmed.length());
    boolean lastSpace = false;
    for (int i = 0; i < trimmed.length(); i++) {
      char c = trimmed.charAt(i);
      if (c == ' ' || c == '\t') {
        if (!lastSpace) {
          sb.append(' ');
          lastSpace = true;
        }
      } else {
        sb.append(c);
        lastSpace = false;
      }
    }
    return sb.toString();
  }
}
