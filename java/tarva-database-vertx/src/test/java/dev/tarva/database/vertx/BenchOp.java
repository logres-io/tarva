package dev.tarva.database.vertx;

@FunctionalInterface
interface BenchOp {

  Object run(int iteration) throws Exception;
}
