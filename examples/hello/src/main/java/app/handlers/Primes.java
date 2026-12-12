package app.handlers;

import io.belac.larajava.foundation.Tasks;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.Map;

/// A CPU-heavy handler: counting primes is pure computation, so it runs on the platform CPU pool
/// through `Tasks.compute`, not on the request's virtual thread.
public final class Primes {

  private static final long MAX_LIMIT = 5_000_000;

  private Primes() {}

  /// `GET /api/primes/{limit}`
  public static Response count(Request request) throws Exception {
    long limit = request.paramLong("limit");
    if (limit > MAX_LIMIT) {
      throw new HttpException(422, "The limit may not be greater than " + MAX_LIMIT + ".");
    }
    long primes = Tasks.compute(() -> sieve((int) limit));
    return Response.json(Map.of("limit", limit, "primes", primes));
  }

  static long sieve(int limit) {
    if (limit < 2) {
      return 0;
    }
    boolean[] composite = new boolean[limit + 1];
    long count = 0;
    for (int i = 2; i <= limit; i++) {
      if (!composite[i]) {
        count++;
        for (long j = (long) i * i; j <= limit; j += i) {
          composite[(int) j] = true;
        }
      }
    }
    return count;
  }
}
