package io.belac.larajava.httpclient;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/// Encodes form fields and [Attachment]s into a `multipart/form-data` payload.
final class MultipartEncoder {

  private MultipartEncoder() {}

  static byte[] encode(
      String boundary,
      Map<String, String> formFields,
      Map<String, Attachment> attachments) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
    for (Map.Entry<String, String> field : formFields.entrySet()) {
      write(out, "--" + boundary + "\r\n");
      write(out, "Content-Disposition: form-data; name=\"" + sanitize(field.getKey()) + "\"\r\n\r\n");
      write(out, field.getValue());
      write(out, "\r\n");
    }
    for (Map.Entry<String, Attachment> entry : attachments.entrySet()) {
      Attachment att = entry.getValue();
      write(out, "--" + boundary + "\r\n");
      write(out, "Content-Disposition: form-data; name=\"" + sanitize(entry.getKey())
          + "\"; filename=\"" + sanitize(att.filename()) + "\"\r\n");
      write(out, "Content-Type: " + att.resolvedContentType() + "\r\n\r\n");
      byte[] data = att.readBytes();
      out.write(data, 0, data.length);
      write(out, "\r\n");
    }
    write(out, "--" + boundary + "--\r\n");
    return out.toByteArray();
  }

  private static void write(ByteArrayOutputStream out, String s) {
    byte[] b = s.getBytes(StandardCharsets.UTF_8);
    out.write(b, 0, b.length);
  }

  private static String sanitize(String s) {
    return s.replace("\"", "").replace("\r", "").replace("\n", "");
  }
}
