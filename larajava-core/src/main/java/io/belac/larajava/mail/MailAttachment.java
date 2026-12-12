package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/// An email file attachment (regular or inline CID).
@ValueBased
public record MailAttachment(
    String filename,
    byte[] data,
    String contentType,
    boolean inline,
    @Nullable String contentId) {

  public MailAttachment {
    if (filename.isBlank()) {
      throw new IllegalArgumentException("attachment filename must not be blank");
    }
    data = data.clone();
  }

  public static MailAttachment of(String filename, byte[] data, String contentType) {
    return new MailAttachment(filename, data, contentType, false, null);
  }

  public static MailAttachment fromPath(Path path, String contentType) {
    try {
      byte[] bytes = Files.readAllBytes(path);
      String name = path.getFileName() == null ? "attachment" : path.getFileName().toString();
      return new MailAttachment(name, bytes, contentType, false, null);
    } catch (IOException e) {
      throw new MailException("failed to read mail attachment from " + path, e);
    }
  }

  public static MailAttachment inline(
      String contentId, String filename, byte[] data, String contentType) {
    return new MailAttachment(filename, data, contentType, true, contentId);
  }
}
