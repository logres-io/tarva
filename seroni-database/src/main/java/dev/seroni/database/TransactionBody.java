package dev.seroni.database;

/// The work of a transaction.
@FunctionalInterface
public interface TransactionBody {
  void run() throws Exception;
}
