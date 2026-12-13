package dev.seroni.json;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.http.ByteChunksBody;
import dev.seroni.http.Response;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonZeroCopyBodyTest {

  private static final com.sun.management.ThreadMXBean THREADS =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  @Test
  void singleChunkAndMultiChunkJsonBodiesMatchExactBytes() {
    Map<String, Object> small = Map.of("status", "ok", "count", 3);
    Response smallResp = Response.json(small);
    assertThat(smallResp.body()).isInstanceOf(ByteChunksBody.class);
    ByteChunksBody smallChunks = (ByteChunksBody) smallResp.body();
    assertThat(smallChunks.chunks().length).isEqualTo(1);
    assertThat(smallResp.bodyBytes()).isEqualTo(Json.bytes(small));

    List<Map<String, Object>> rows = new ArrayList<>();
    for (int i = 0; i < 60; i++) {
      rows.add(Map.of(
          "id", i + 1,
          "title", "Post title number " + i,
          "body", "Lorem ipsum dolor sit amet, consectetur adipiscing elit, row " + i));
    }
    Response largeResp = Response.json(Map.of("data", rows));
    assertThat(largeResp.body()).isInstanceOf(ByteChunksBody.class);
    ByteChunksBody largeChunks = (ByteChunksBody) largeResp.body();
    assertThat(largeChunks.chunks().length).isGreaterThan(1);
    byte[] expected = Json.bytes(Map.of("data", rows));
    assertThat(largeChunks.length()).isEqualTo(expected.length);
    assertThat(largeResp.bodyBytes()).isEqualTo(expected);
  }

  @Test
  void chunkedJsonBodyAllocatesLessThanCopyingByteArrayOnPaginatedPayload() {
    List<Map<String, Object>> rows = new ArrayList<>();
    for (int i = 0; i < 30; i++) {
      rows.add(Map.of(
          "id", i + 1,
          "title", "Post title number " + i,
          "excerpt", "A realistic paginated JSON item body with enough text to span blocks " + i));
    }
    Map<String, Object> payload = Map.of("data", rows, "total", 300, "per_page", 30);

    for (int i = 0; i < 5_000; i++) {
      Json.bytes(payload);
      Json.writeBody(payload);
    }

    int runs = 5_000;
    long tid = Thread.currentThread().threadId();

    long beforeCopy = THREADS.getThreadAllocatedBytes(tid);
    for (int i = 0; i < runs; i++) {
      Json.bytes(payload);
    }
    long copyBytesPerCall = (THREADS.getThreadAllocatedBytes(tid) - beforeCopy) / runs;

    long beforeZeroCopy = THREADS.getThreadAllocatedBytes(tid);
    for (int i = 0; i < runs; i++) {
      Json.writeBody(payload);
    }
    long zeroCopyBytesPerCall = (THREADS.getThreadAllocatedBytes(tid) - beforeZeroCopy) / runs;

    assertThat(zeroCopyBytesPerCall)
        .as("zero-copy JSON body bytes (%d) vs copying Json.bytes (%d)",
            zeroCopyBytesPerCall, copyBytesPerCall)
        .isLessThan(copyBytesPerCall);
  }
}
