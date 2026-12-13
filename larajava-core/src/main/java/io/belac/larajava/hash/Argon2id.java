package io.belac.larajava.hash;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import org.jspecify.annotations.Nullable;

/// Pure-Java RFC 9106 Argon2id (`$argon2id$v=19$...`) password hashing implementation.
final class Argon2id {

  static final int VERSION = 0x13;
  static final int TYPE_ID = 2;
  static final int DEFAULT_MEMORY_KIB = 65_536;
  static final int DEFAULT_TIME_COST = 3;
  static final int DEFAULT_PARALLELISM = 1;
  static final int SALT_LENGTH = 16;
  static final int TAG_LENGTH = 32;

  private static final int BLOCK_LONGS = 128;
  private static final int BLOCK_BYTES = 1024;
  private static final int SYNC_POINTS = 4;
  private static final byte[] EMPTY = new byte[0];
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder B64_ENC = Base64.getEncoder().withoutPadding();
  private static final Base64.Decoder B64_DEC = Base64.getDecoder();

  private Argon2id() {}

  static String hash(String password, int memoryKiB, int timeCost, int parallelism) {
    validateParams(memoryKiB, timeCost, parallelism);
    byte[] salt = new byte[SALT_LENGTH];
    RANDOM.nextBytes(salt);
    byte[] tag =
        hashRaw(
            password.getBytes(StandardCharsets.UTF_8),
            salt,
            EMPTY,
            EMPTY,
            memoryKiB,
            timeCost,
            parallelism,
            TAG_LENGTH);
    return formatPhc(memoryKiB, timeCost, parallelism, salt, tag);
  }

  static boolean check(String password, String storedHash) {
    ParsedHash parsed = parse(storedHash);
    if (parsed == null) {
      return false;
    }
    byte[] computed =
        hashRaw(
            password.getBytes(StandardCharsets.UTF_8),
            parsed.salt(),
            EMPTY,
            EMPTY,
            parsed.memoryKiB(),
            parsed.timeCost(),
            parsed.parallelism(),
            parsed.tag().length);
    return MessageDigest.isEqual(computed, parsed.tag());
  }

  static boolean isArgon2idHash(String storedHash) {
    return storedHash.startsWith("$argon2id$");
  }

  static boolean matchesParams(String storedHash, int memoryKiB, int timeCost, int parallelism) {
    ParsedHash parsed = parse(storedHash);
    return parsed != null
        && parsed.memoryKiB() == memoryKiB
        && parsed.timeCost() == timeCost
        && parsed.parallelism() == parallelism;
  }

  static void validateParams(int memoryKiB, int timeCost, int parallelism) {
    if (parallelism < 1 || parallelism > 255) {
      throw new IllegalArgumentException("ARGON2_THREADS must be between 1 and 255, not " + parallelism);
    }
    int minMemory = 8 * parallelism;
    if (memoryKiB < minMemory) {
      throw new IllegalArgumentException(
          "ARGON2_MEMORY must be at least " + minMemory + " KiB, not " + memoryKiB);
    }
    if (timeCost < 1) {
      throw new IllegalArgumentException("ARGON2_TIME must be at least 1, not " + timeCost);
    }
  }

  /// Low-level RFC 9106 Argon2id tag derivation (exposed package-privately for RFC vector tests).
  static byte[] hashRaw(
      byte[] password,
      byte[] salt,
      byte[] secret,
      byte[] associatedData,
      int memoryKiB,
      int timeCost,
      int parallelism,
      int tagLength) {
    validateParams(memoryKiB, timeCost, parallelism);
    if (tagLength < 4) {
      throw new IllegalArgumentException("tagLength must be >= 4");
    }

    int segmentLength = memoryKiB / (SYNC_POINTS * parallelism);
    int laneLength = segmentLength * SYNC_POINTS;
    int memoryBlocks = laneLength * parallelism;

    // H_0 = BLAKE2b-64(p, T, m, t, v, y, len(P), P, len(S), S, len(K), K, len(X), X)
    Blake2b h0Hash = new Blake2b(64);
    h0Hash.updateLe32(parallelism);
    h0Hash.updateLe32(tagLength);
    h0Hash.updateLe32(memoryKiB);
    h0Hash.updateLe32(timeCost);
    h0Hash.updateLe32(VERSION);
    h0Hash.updateLe32(TYPE_ID);
    h0Hash.updateLe32(password.length);
    h0Hash.update(password);
    h0Hash.updateLe32(salt.length);
    h0Hash.update(salt);
    h0Hash.updateLe32(secret.length);
    h0Hash.update(secret);
    h0Hash.updateLe32(associatedData.length);
    h0Hash.update(associatedData);
    byte[] h0 = h0Hash.digest();

    long[][] blocks = new long[memoryBlocks][BLOCK_LONGS];
    byte[] initInput = new byte[72];
    System.arraycopy(h0, 0, initInput, 0, 64);

    for (int lane = 0; lane < parallelism; lane++) {
      int laneOffset = lane * laneLength;
      writeLe32(initInput, 64, 0);
      writeLe32(initInput, 68, lane);
      bytesToLongs(hashLong(initInput, BLOCK_BYTES), blocks[laneOffset]);

      writeLe32(initInput, 64, 1);
      bytesToLongs(hashLong(initInput, BLOCK_BYTES), blocks[laneOffset + 1]);
    }

    long[] addressBlock = new long[BLOCK_LONGS];
    long[] inputBlock = new long[BLOCK_LONGS];
    long[] zeroBlock = new long[BLOCK_LONGS];
    long[] tmpR = new long[BLOCK_LONGS];
    long[] tmpZ = new long[BLOCK_LONGS];

    for (int pass = 0; pass < timeCost; pass++) {
      for (int slice = 0; slice < SYNC_POINTS; slice++) {
        boolean dataIndependent = pass == 0 && slice < 2;
        for (int lane = 0; lane < parallelism; lane++) {
          int laneOffset = lane * laneLength;
          int startingIndex = (pass == 0 && slice == 0) ? 2 : 0;
          int addressCounter = 0;

          if (dataIndependent) {
            Arrays.fill(inputBlock, 0L);
            inputBlock[0] = pass;
            inputBlock[1] = lane;
            inputBlock[2] = slice;
            inputBlock[3] = memoryBlocks;
            inputBlock[4] = timeCost;
            inputBlock[5] = TYPE_ID;
            if (pass == 0 && slice == 0) {
              inputBlock[6] = ++addressCounter;
              nextAddresses(addressBlock, inputBlock, zeroBlock, tmpR, tmpZ);
            }
          }

          int currOffset = laneOffset + slice * segmentLength + startingIndex;
          int prevOffset =
              (currOffset % laneLength == 0) ? (currOffset + laneLength - 1) : (currOffset - 1);

          for (int index = startingIndex; index < segmentLength; index++) {
            long pseudoRand;
            if (dataIndependent) {
              int addrIdx = index % BLOCK_LONGS;
              if (addrIdx == 0) {
                inputBlock[6] = ++addressCounter;
                nextAddresses(addressBlock, inputBlock, zeroBlock, tmpR, tmpZ);
              }
              pseudoRand = addressBlock[addrIdx];
            } else {
              pseudoRand = blocks[prevOffset][0];
            }

            int j1 = (int) pseudoRand;
            int j2 = (int) (pseudoRand >>> 32);
            int refLane = (pass == 0 && slice == 0) ? lane : Integer.remainderUnsigned(j2, parallelism);
            int refIndex =
                indexAlpha(pass, slice, index, segmentLength, laneLength, refLane == lane, j1);
            int refOffset = refLane * laneLength + refIndex;

            compressBlock(
                blocks[prevOffset], blocks[refOffset], blocks[currOffset], pass > 0, tmpR, tmpZ);

            prevOffset = currOffset;
            currOffset++;
          }
        }
      }
    }

    long[] finalBlock = new long[BLOCK_LONGS];
    System.arraycopy(blocks[laneLength - 1], 0, finalBlock, 0, BLOCK_LONGS);
    for (int lane = 1; lane < parallelism; lane++) {
      long[] lastOfLane = blocks[lane * laneLength + laneLength - 1];
      for (int i = 0; i < BLOCK_LONGS; i++) {
        finalBlock[i] ^= lastOfLane[i];
      }
    }

    byte[] finalBytes = longsToBytes(finalBlock);
    return hashLong(finalBytes, tagLength);
  }

  private static void nextAddresses(
      long[] addressBlock, long[] inputBlock, long[] zeroBlock, long[] tmpR, long[] tmpZ) {
    compressBlock(zeroBlock, inputBlock, addressBlock, false, tmpR, tmpZ);
    compressBlock(zeroBlock, addressBlock, addressBlock, false, tmpR, tmpZ);
  }

  private static int indexAlpha(
      int pass,
      int slice,
      int index,
      int segmentLength,
      int laneLength,
      boolean sameLane,
      int j1) {
    int refAreaSize;
    if (pass == 0) {
      if (slice == 0) {
        refAreaSize = index - 1;
      } else if (sameLane) {
        refAreaSize = slice * segmentLength + index - 1;
      } else {
        refAreaSize = slice * segmentLength + (index == 0 ? -1 : 0);
      }
    } else if (sameLane) {
      refAreaSize = laneLength - segmentLength + index - 1;
    } else {
      refAreaSize = laneLength - segmentLength + (index == 0 ? -1 : 0);
    }

    long relPos = Integer.toUnsignedLong(j1);
    relPos = (relPos * relPos) >>> 32;
    relPos = refAreaSize - 1L - ((refAreaSize * relPos) >>> 32);

    int startPos = (pass != 0 && slice != SYNC_POINTS - 1) ? (slice + 1) * segmentLength : 0;
    return (int) ((startPos + relPos) % laneLength);
  }

  private static void compressBlock(
      long[] x, long[] y, long[] out, boolean xorOutput, long[] r, long[] z) {
    for (int i = 0; i < BLOCK_LONGS; i++) {
      long xor = x[i] ^ y[i];
      r[i] = xor;
      z[i] = xor;
    }

    // Apply Blake2 round function P row-wise (8 rows of 16 longs).
    for (int row = 0; row < 8; row++) {
      int b = row * 16;
      permute(
          z, b, b + 1, b + 2, b + 3, b + 4, b + 5, b + 6, b + 7, b + 8, b + 9, b + 10, b + 11,
          b + 12, b + 13, b + 14, b + 15);
    }

    // Apply P column-wise (8 columns of 16 longs, 2 longs per row).
    for (int col = 0; col < 8; col++) {
      int b = col * 2;
      permute(
          z, b, b + 1, b + 16, b + 17, b + 32, b + 33, b + 48, b + 49, b + 64, b + 65, b + 80,
          b + 81, b + 96, b + 97, b + 112, b + 113);
    }

    if (xorOutput) {
      for (int i = 0; i < BLOCK_LONGS; i++) {
        out[i] ^= z[i] ^ r[i];
      }
    } else {
      for (int i = 0; i < BLOCK_LONGS; i++) {
        out[i] = z[i] ^ r[i];
      }
    }
  }

  private static void permute(
      long[] s,
      int i0,
      int i1,
      int i2,
      int i3,
      int i4,
      int i5,
      int i6,
      int i7,
      int i8,
      int i9,
      int i10,
      int i11,
      int i12,
      int i13,
      int i14,
      int i15) {
    gb(s, i0, i4, i8, i12);
    gb(s, i1, i5, i9, i13);
    gb(s, i2, i6, i10, i14);
    gb(s, i3, i7, i11, i15);
    gb(s, i0, i5, i10, i15);
    gb(s, i1, i6, i11, i12);
    gb(s, i2, i7, i8, i13);
    gb(s, i3, i4, i9, i14);
  }

  private static void gb(long[] s, int a, int b, int c, int d) {
    s[a] = fBlaMka(s[a], s[b]);
    s[d] = Long.rotateRight(s[d] ^ s[a], 32);
    s[c] = fBlaMka(s[c], s[d]);
    s[b] = Long.rotateRight(s[b] ^ s[c], 24);
    s[a] = fBlaMka(s[a], s[b]);
    s[d] = Long.rotateRight(s[d] ^ s[a], 16);
    s[c] = fBlaMka(s[c], s[d]);
    s[b] = Long.rotateRight(s[b] ^ s[c], 63);
  }

  private static long fBlaMka(long x, long y) {
    return x + y + 2L * (x & 0xFFFF_FFFFL) * (y & 0xFFFF_FFFFL);
  }

  /// Variable-length hash H'(X, outLen) per RFC 9106 Section 3.3.
  private static byte[] hashLong(byte[] input, int outLen) {
    if (outLen <= 64) {
      Blake2b b = new Blake2b(outLen);
      b.updateLe32(outLen);
      b.update(input);
      return b.digest();
    }
    byte[] out = new byte[outLen];
    Blake2b first = new Blake2b(64);
    first.updateLe32(outLen);
    first.update(input);
    byte[] v = first.digest();
    System.arraycopy(v, 0, out, 0, 32);
    int outPos = 32;
    int remaining = outLen - 32;
    while (remaining > 64) {
      v = Blake2b.hash(64, v);
      System.arraycopy(v, 0, out, outPos, 32);
      outPos += 32;
      remaining -= 32;
    }
    byte[] last = Blake2b.hash(remaining, v);
    System.arraycopy(last, 0, out, outPos, remaining);
    return out;
  }

  private static String formatPhc(
      int memoryKiB, int timeCost, int parallelism, byte[] salt, byte[] tag) {
    return "$argon2id$v="
        + VERSION
        + "$m="
        + memoryKiB
        + ",t="
        + timeCost
        + ",p="
        + parallelism
        + "$"
        + B64_ENC.encodeToString(salt)
        + "$"
        + B64_ENC.encodeToString(tag);
  }

  private static @Nullable ParsedHash parse(String encoded) {
    if (!encoded.startsWith("$argon2id$")) {
      return null;
    }
    String[] parts = encoded.split("\\$");
    // ["", "argon2id", "v=19", "m=...,t=...,p=...", salt, tag]
    if (parts.length != 6 || !"argon2id".equals(parts[1]) || !("v=" + VERSION).equals(parts[2])) {
      return null;
    }
    String[] params = parts[3].split(",");
    if (params.length != 3
        || !params[0].startsWith("m=")
        || !params[1].startsWith("t=")
        || !params[2].startsWith("p=")) {
      return null;
    }
    try {
      int m = Integer.parseInt(params[0].substring(2));
      int t = Integer.parseInt(params[1].substring(2));
      int p = Integer.parseInt(params[2].substring(2));
      if (p < 1 || p > 255 || m < 8 * p || t < 1) {
        return null;
      }
      byte[] salt = B64_DEC.decode(parts[4]);
      byte[] tag = B64_DEC.decode(parts[5]);
      if (salt.length < 8 || tag.length < 4) {
        return null;
      }
      return new ParsedHash(m, t, p, salt, tag);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static void writeLe32(byte[] buf, int off, int value) {
    buf[off] = (byte) value;
    buf[off + 1] = (byte) (value >>> 8);
    buf[off + 2] = (byte) (value >>> 16);
    buf[off + 3] = (byte) (value >>> 24);
  }

  private static void bytesToLongs(byte[] in, long[] out) {
    for (int i = 0; i < out.length; i++) {
      int off = i << 3;
      out[i] =
          (in[off] & 0xFFL)
              | ((in[off + 1] & 0xFFL) << 8)
              | ((in[off + 2] & 0xFFL) << 16)
              | ((in[off + 3] & 0xFFL) << 24)
              | ((in[off + 4] & 0xFFL) << 32)
              | ((in[off + 5] & 0xFFL) << 40)
              | ((in[off + 6] & 0xFFL) << 48)
              | ((in[off + 7] & 0xFFL) << 56);
    }
  }

  private static byte[] longsToBytes(long[] in) {
    byte[] out = new byte[in.length << 3];
    for (int i = 0; i < in.length; i++) {
      int off = i << 3;
      long v = in[i];
      out[off] = (byte) v;
      out[off + 1] = (byte) (v >>> 8);
      out[off + 2] = (byte) (v >>> 16);
      out[off + 3] = (byte) (v >>> 24);
      out[off + 4] = (byte) (v >>> 32);
      out[off + 5] = (byte) (v >>> 40);
      out[off + 6] = (byte) (v >>> 48);
      out[off + 7] = (byte) (v >>> 56);
    }
    return out;
  }
}
