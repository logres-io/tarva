package dev.tarva.storage;

import dev.tarva.aws.AwsSigV4;
import dev.tarva.http.Method;
import dev.tarva.httpclient.ClientResponse;
import dev.tarva.httpclient.Http;
import dev.tarva.httpclient.StreamedResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// S3-compatible object [StorageDisk] (AWS S3, Cloudflare R2, MinIO, DigitalOcean Spaces) built
/// directly on Tarva's virtual-thread [Http] client and [AwsSigV4] with zero third-party SDK
/// dependencies.
public final class S3Disk implements StorageDisk {

  private static final Logger LOG = LoggerFactory.getLogger(S3Disk.class);
  private static final String EVERYONE = "http://acs.amazonaws.com/groups/global/AllUsers";
  private static final long SLOWEST_BYTES_PER_SECOND = 128 * 1024;

  private final String name;
  private final S3Config config;
  private final InstantSource clock;

  public S3Disk(S3Config config, InstantSource clock) {
    this("s3", config, clock);
  }

  public S3Disk(String name, S3Config config, InstantSource clock) {
    this.name = name;
    this.config = config;
    this.clock = clock;
  }

  @Override
  public String diskName() {
    return name;
  }

  @Override
  public void put(String path, byte[] contents, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    putBytes(clean, contents, StoragePath.guessMimeType(clean), visibility);
  }

  @Override
  public void putStream(
      String path,
      InputStream stream,
      long contentLength,
      @Nullable String contentType,
      Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    String mime =
        contentType == null || contentType.isBlank()
            ? StoragePath.guessMimeType(clean)
            : contentType;
    Path file = null;
    try {
      // S3 wants the length and the hash before the data, so the data waits in a file.
      file = Files.createTempFile("tarva-s3-", ".upload");
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), digest)) {
        stream.transferTo(out);
      }
      putFile(clean, file, HexFormat.of().formatHex(digest.digest()), mime, visibility);
    } catch (IOException e) {
      throw new StorageException("failed to read upload stream for '" + clean + "'", e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    } finally {
      deleteQuietly(file);
    }
  }

  private void putFile(
      String cleanPath, Path file, String sha256, String contentType, Visibility visibility)
      throws IOException {
    URI uri = objectUri(cleanPath);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.PUT,
            uri,
            putHeaders(contentType, visibility),
            sha256,
            config.credentials(),
            "s3",
            clock.instant());
    // The time limit covers sending the file, so a large one gets longer.
    Duration limit = Duration.ofSeconds(30 + Files.size(file) / SLOWEST_BYTES_PER_SECOND);
    requirePut(
        cleanPath,
        Http.headers(signed).timeout(limit).bodyFile(file, contentType).put(uri.toString()));
  }

  private static void deleteQuietly(@Nullable Path file) {
    if (file == null) {
      return;
    }
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      LOG.warn("could not delete the temporary file {}", file, e);
    }
  }

  private void putBytes(String cleanPath, byte[] bytes, String contentType, Visibility visibility) {
    URI uri = objectUri(cleanPath);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.PUT,
            uri,
            putHeaders(contentType, visibility),
            bytes,
            config.credentials(),
            "s3",
            clock.instant());
    requirePut(cleanPath, Http.headers(signed).body(bytes, contentType).put(uri.toString()));
  }

  private static Map<String, String> putHeaders(String contentType, Visibility visibility) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("Content-Type", contentType);
    if (visibility == Visibility.PUBLIC) {
      headers.put("x-amz-acl", "public-read");
    }
    return headers;
  }

  private static void requirePut(String cleanPath, ClientResponse response) {
    if (!response.successful()) {
      throw new StorageException(
          "S3 PUT failed for '" + cleanPath + "' with HTTP " + response.status());
    }
  }

  @Override
  public @Nullable byte[] get(String path) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = objectUri(clean);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.GET, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
    ClientResponse response = Http.headers(signed).get(uri.toString());
    if (response.status() == 404) {
      return null;
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 GET failed for '" + clean + "' with HTTP " + response.status());
    }
    return response.body();
  }

  @Override
  public InputStream readStream(String path) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = objectUri(clean);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.GET, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
    StreamedResponse response = Http.headers(signed).stream(Method.GET, uri.toString());
    if (response.successful()) {
      return response.body();
    }
    response.close();
    if (response.status() == 404) {
      throw new StorageFileNotFoundException(clean);
    }
    throw new StorageException("S3 GET failed for '" + clean + "' with HTTP " + response.status());
  }

  @Override
  public boolean exists(String path) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = objectUri(clean);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.HEAD, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
    ClientResponse response = Http.headers(signed).head(uri.toString());
    if (response.status() == 404) {
      return false;
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 HEAD failed for '" + clean + "' with HTTP " + response.status());
    }
    return true;
  }

  @Override
  public boolean delete(String path) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = objectUri(clean);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.DELETE,
            uri,
            Map.of(),
            new byte[0],
            config.credentials(),
            "s3",
            clock.instant());
    ClientResponse response = Http.headers(signed).delete(uri.toString());
    if (response.status() == 404) {
      return false;
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 DELETE failed for '" + clean + "' with HTTP " + response.status());
    }
    return true;
  }

  @Override
  public void copy(String from, String to) {
    String src = StoragePath.normalizeFile(from);
    String dst = StoragePath.normalizeFile(to);
    URI uri = objectUri(dst);
    String copySource = "/" + config.bucket() + "/" + AwsSigV4.awsEncode(src, false);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.PUT,
            uri,
            Map.of("x-amz-copy-source", copySource),
            new byte[0],
            config.credentials(),
            "s3",
            clock.instant());
    ClientResponse response = Http.headers(signed).put(uri.toString());
    if (response.status() == 404) {
      throw new StorageFileNotFoundException(src);
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 COPY failed from '" + src + "' to '" + dst + "' with HTTP " + response.status());
    }
  }

  @Override
  public void move(String from, String to) {
    copy(from, to);
    delete(from);
  }

  /// Takes two requests, as S3 keeps the visibility apart from the rest. It is
  /// [Visibility#PRIVATE] here when the service does not say; [#visibility] throws then.
  @Override
  public FileMetadata metadata(String path) {
    FileMetadata found = head(path);
    ClientResponse acl = getAcl(found.path());
    return acl.successful()
        ? new FileMetadata(
            found.path(),
            found.size(),
            found.lastModified(),
            found.contentType(),
            visibilityIn(acl.text()))
        : found;
  }

  @Override
  public long size(String path) {
    return head(path).size();
  }

  @Override
  public Instant lastModified(String path) {
    return head(path).lastModified();
  }

  @Override
  public String mimeType(String path) {
    return head(path).contentType();
  }

  private FileMetadata head(String path) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = objectUri(clean);
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.HEAD, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
    ClientResponse response = Http.headers(signed).head(uri.toString());
    if (response.status() == 404) {
      throw new StorageFileNotFoundException(clean);
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 HEAD failed for '" + clean + "' with HTTP " + response.status());
    }
    long size = parseLongHeader(response.header("Content-Length"), 0L);
    String contentType = response.header("Content-Type");
    if (contentType == null || contentType.isBlank()) {
      contentType = StoragePath.guessMimeType(clean);
    }
    Instant modified = parseHttpDate(response.header("Last-Modified"), clock.instant());
    return new FileMetadata(clean, size, modified, contentType, Visibility.PRIVATE);
  }

  @Override
  public Visibility visibility(String path) {
    String clean = StoragePath.normalizeFile(path);
    ClientResponse response = getAcl(clean);
    if (response.status() == 404) {
      throw new StorageFileNotFoundException(clean);
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 visibility failed for '" + clean + "' with HTTP " + response.status());
    }
    return visibilityIn(response.text());
  }

  private ClientResponse getAcl(String clean) {
    URI uri = URI.create(objectUri(clean) + "?acl=");
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.GET, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
    return Http.headers(signed).get(uri.toString());
  }

  /// Public when the access control list lets everyone read.
  private static Visibility visibilityIn(String acl) {
    int start = acl.indexOf("<Grant>");
    while (start >= 0) {
      int end = acl.indexOf("</Grant>", start);
      if (end < 0) {
        break;
      }
      String grant = acl.substring(start, end);
      String permission = extractSingleTag(grant, "Permission");
      if (EVERYONE.equals(extractSingleTag(grant, "URI"))
          && ("READ".equals(permission) || "FULL_CONTROL".equals(permission))) {
        return Visibility.PUBLIC;
      }
      start = acl.indexOf("<Grant>", end);
    }
    return Visibility.PRIVATE;
  }

  @Override
  public void setVisibility(String path, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    URI uri = URI.create(objectUri(clean) + "?acl=");
    String acl = visibility == Visibility.PUBLIC ? "public-read" : "private";
    Map<String, String> signed =
        AwsSigV4.signHeaders(
            Method.PUT,
            uri,
            Map.of("x-amz-acl", acl),
            new byte[0],
            config.credentials(),
            "s3",
            clock.instant());
    ClientResponse response = Http.headers(signed).put(uri.toString());
    if (response.status() == 404) {
      throw new StorageFileNotFoundException(clean);
    }
    if (!response.successful()) {
      throw new StorageException(
          "S3 setVisibility failed for '" + clean + "' with HTTP " + response.status());
    }
  }

  @Override
  public List<String> files(String directory) {
    return listObjects(directory, true, false);
  }

  @Override
  public List<String> allFiles(String directory) {
    return listObjects(directory, false, false);
  }

  @Override
  public List<String> directories(String directory) {
    return listObjects(directory, true, true);
  }

  @Override
  public List<String> allDirectories(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    TreeSet<String> dirs = new TreeSet<>();
    for (String file : allFiles(directory)) {
      int idx = file.indexOf('/', prefix.length());
      while (idx > 0) {
        dirs.add(file.substring(0, idx));
        idx = file.indexOf('/', idx + 1);
      }
    }
    return List.copyOf(dirs);
  }

  @Override
  public void makeDirectory(String path) {
    // Object stores are prefix-based; directories are virtual.
    StoragePath.normalizeDirectory(path);
  }

  @Override
  public void deleteDirectory(String directory) {
    List<String> keys = allFiles(directory);
    delete(keys);
  }

  @Override
  public String url(String path) {
    String clean = StoragePath.normalizeFile(path);
    if (config.publicUrl() != null) {
      String base =
          config.publicUrl().endsWith("/")
              ? config.publicUrl().substring(0, config.publicUrl().length() - 1)
              : config.publicUrl();
      return base + "/" + AwsSigV4.awsEncode(clean, false);
    }
    return objectUri(clean).toString();
  }

  @Override
  public String temporaryUrl(String path, Duration lifetime) {
    String clean = StoragePath.normalizeFile(path);
    return AwsSigV4.presignUrl(
        Method.GET, objectUri(clean), lifetime, config.credentials(), "s3", clock.instant(), null);
  }

  @Override
  public String temporaryUploadUrl(String path, Duration lifetime, @Nullable String contentType) {
    String clean = StoragePath.normalizeFile(path);
    return AwsSigV4.presignUrl(
        Method.PUT,
        objectUri(clean),
        lifetime,
        config.credentials(),
        "s3",
        clock.instant(),
        contentType);
  }

  private List<String> listObjects(String directory, boolean delimiter, boolean commonPrefixesOnly) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    List<String> out = new ArrayList<>();
    String token = null;

    while (true) {
      StringBuilder query = new StringBuilder("list-type=2");
      if (!prefix.isEmpty()) {
        query.append("&prefix=").append(AwsSigV4.awsEncode(prefix, true));
      }
      if (delimiter) {
        query.append("&delimiter=%2F");
      }
      if (token != null && !token.isEmpty()) {
        query.append("&continuation-token=").append(AwsSigV4.awsEncode(token, true));
      }
      URI uri = URI.create(bucketBaseUrl() + "/?" + query);
      Map<String, String> signed =
          AwsSigV4.signHeaders(
              Method.GET, uri, Map.of(), new byte[0], config.credentials(), "s3", clock.instant());
      ClientResponse response = Http.headers(signed).get(uri.toString());
      if (!response.successful()) {
        throw new StorageException("S3 ListObjectsV2 failed with HTTP " + response.status());
      }
      String xml = response.text();
      if (commonPrefixesOnly) {
        for (String cp : extractTagValues(xml, "CommonPrefixes", "Prefix")) {
          String stripped = cp.endsWith("/") ? cp.substring(0, cp.length() - 1) : cp;
          if (!stripped.isEmpty()) {
            out.add(stripped);
          }
        }
      } else {
        for (String key : extractTagValues(xml, "Contents", "Key")) {
          if (!key.endsWith("/")) {
            out.add(key);
          }
        }
      }
      String truncated = extractSingleTag(xml, "IsTruncated");
      if (!"true".equalsIgnoreCase(truncated)) {
        break;
      }
      token = extractSingleTag(xml, "NextContinuationToken");
      if (token == null || token.isEmpty()) {
        break;
      }
    }
    Collections.sort(out);
    return List.copyOf(out);
  }

  private URI objectUri(String normalizedPath) {
    return URI.create(bucketBaseUrl() + "/" + AwsSigV4.awsEncode(normalizedPath, false));
  }

  private String bucketBaseUrl() {
    String endpoint = config.endpoint();
    if (endpoint != null && !endpoint.isEmpty()) {
      String clean = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
      if (config.pathStyle()) {
        return clean + "/" + config.bucket();
      }
      URI u = URI.create(clean);
      String port = u.getPort() > 0 ? ":" + u.getPort() : "";
      return u.getScheme() + "://" + config.bucket() + "." + u.getHost() + port;
    }
    if (config.pathStyle()) {
      return "https://s3." + config.credentials().region() + ".amazonaws.com/" + config.bucket();
    }
    return "https://" + config.bucket() + ".s3." + config.credentials().region() + ".amazonaws.com";
  }

  private static List<String> extractTagValues(String xml, String parentTag, String childTag) {
    List<String> results = new ArrayList<>();
    String parentOpen = "<" + parentTag + ">";
    String parentClose = "</" + parentTag + ">";
    int pos = 0;
    while (true) {
      int start = xml.indexOf(parentOpen, pos);
      if (start < 0) {
        break;
      }
      int end = xml.indexOf(parentClose, start + parentOpen.length());
      if (end < 0) {
        break;
      }
      String block = xml.substring(start + parentOpen.length(), end);
      String value = extractSingleTag(block, childTag);
      if (value != null) {
        results.add(value);
      }
      pos = end + parentClose.length();
    }
    return results;
  }

  private static @Nullable String extractSingleTag(String xml, String tag) {
    String open = "<" + tag + ">";
    String close = "</" + tag + ">";
    int start = xml.indexOf(open);
    if (start < 0) {
      return null;
    }
    int end = xml.indexOf(close, start + open.length());
    if (end < 0) {
      return null;
    }
    return unescapeXml(xml.substring(start + open.length(), end));
  }

  private static String unescapeXml(String raw) {
    return raw.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'");
  }

  private static long parseLongHeader(@Nullable String value, long fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return Long.parseLong(value.strip());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private static Instant parseHttpDate(@Nullable String value, Instant fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return ZonedDateTime.parse(value.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
    } catch (RuntimeException e) {
      return fallback;
    }
  }
}
