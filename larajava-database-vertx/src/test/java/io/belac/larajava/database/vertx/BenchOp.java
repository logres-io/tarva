package io.belac.larajava.database.vertx;

@FunctionalInterface
interface BenchOp {

  Object run(int iteration) throws Exception;
}
