package dev.seroni.database.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.database.Database;
import dev.seroni.database.NotFoundException;
import dev.seroni.database.OptimisticLockException;
import dev.seroni.database.TestDatabase;
import dev.seroni.database.Values;
import dev.seroni.database.schema.Schema;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.testing.TestClient;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OptimisticLockingAndTypedDslTest {

  private TestDatabase test;

  @BeforeEach
  void open() {
    test = TestDatabase.open();
  }

  @AfterEach
  void close() {
    test.close();
  }

  private void createTables() {
    Schema.create("ledger_accounts", t -> {
      t.id();
      t.string("owner");
      t.bigInteger("balance");
      t.version();
    });
    Schema.create("ledger_entries", t -> {
      t.id();
      t.bigInteger("account_id");
      t.bigInteger("amount");
      t.string("memo");
    });
    Schema.create("versioned_docs", t -> {
      t.id();
      t.string("title");
      t.version("rev");
      t.softDeletes();
    });
  }

  @Test
  void createUpdateSaveIncrementAndDeleteEnforceOptimisticLocking() throws Exception {
    test.run(() -> {
      createTables();

      LedgerAccount created = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Ada", LedgerAccount_.BALANCE, 100L));
      assertThat(created.version()).isEqualTo(1L);

      // Update succeeds and bumps version to 2.
      LedgerAccount v2 = Models.update(created, Values.of(LedgerAccount_.BALANCE, 150L));
      assertThat(v2.version()).isEqualTo(2L);
      assertThat(v2.balance()).isEqualTo(150L);

      // Updating stale v1 throws OptimisticLockException (409 Conflict).
      assertThatThrownBy(() -> Models.update(created, Values.of(LedgerAccount_.BALANCE, 200L)))
          .isInstanceOf(OptimisticLockException.class)
          .satisfies(e -> {
            OptimisticLockException ole = (OptimisticLockException) e;
            assertThat(ole.status()).isEqualTo(409);
            assertThat(ole.modelType()).isEqualTo(LedgerAccount.class);
            assertThat(ole.key()).isEqualTo(created.id());
            assertThat(ole.expectedVersion()).isEqualTo(1L);
          });

      // Manual update of @Version column is refused.
      assertThatThrownBy(() -> Models.update(v2, Values.of(LedgerAccount_.VERSION, 99L)))
          .isInstanceOf(IllegalArgumentException.class);

      // Models.save enforces version and bumps to 3.
      LedgerAccount v3 = Models.save(new LedgerAccount(v2.id(), "Ada Lovelace", 175L, v2.version()));
      assertThat(v3.version()).isEqualTo(3L);
      assertThatThrownBy(() -> Models.save(v2))
          .isInstanceOf(OptimisticLockException.class);

      // Models.increment enforces version and bumps to 4.
      LedgerAccount v4 = Models.increment(v3, LedgerAccount_.BALANCE, 25L);
      assertThat(v4.version()).isEqualTo(4L);
      assertThat(v4.balance()).isEqualTo(200L);
      assertThatThrownBy(() -> Models.increment(v3, LedgerAccount_.BALANCE, 10L))
          .isInstanceOf(OptimisticLockException.class);

      // Stale delete throws OptimisticLockException; fresh delete succeeds.
      assertThatThrownBy(() -> Models.delete(v3))
          .isInstanceOf(OptimisticLockException.class);
      assertThat(Models.delete(v4)).isTrue();

      // Updating a deleted row throws NotFoundException (404), NOT 409!
      assertThatThrownBy(() -> Models.update(v4, Values.of(LedgerAccount_.BALANCE, 999L)))
          .isInstanceOf(NotFoundException.class);
    });
  }

  @Test
  void softDeletesRespectVersionAndReplicateResetsVersion() throws Exception {
    test.run(() -> {
      createTables();

      VersionedDoc doc = Models.create(VersionedDoc.class, Values.of(VersionedDoc_.TITLE, "Spec v1"));
      assertThat(doc.rev()).isEqualTo(1);

      VersionedDoc updated = Models.update(doc, Values.of(VersionedDoc_.TITLE, "Spec v2"));
      assertThat(updated.rev()).isEqualTo(2);

      // Stale soft-delete fails with 409.
      assertThatThrownBy(() -> Models.delete(doc))
          .isInstanceOf(OptimisticLockException.class);

      // Fresh soft-delete succeeds and bumps version to 3.
      assertThat(Models.delete(updated)).isTrue();
      VersionedDoc trashed = Models.query(VersionedDoc.class).withTrashed().find(doc.id());
      assertThat(trashed.rev()).isEqualTo(3);
      assertThat(trashed.deletedAt()).isNotNull();

      // Replicate resets version to 1 on the new copy.
      VersionedDoc copy = Models.replicate(updated, Values.of(VersionedDoc_.TITLE, "Copy"));
      assertThat(copy.id()).isNotEqualTo(updated.id());
      assertThat(copy.rev()).isEqualTo(1);
    });
  }

  @Test
  void updateWithRetryAndRetryOnConflictRecoverFromConcurrentWrites() throws Exception {
    test.run(() -> {
      createTables();
      LedgerAccount acc = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Grace", LedgerAccount_.BALANCE, 50L));

      AtomicInteger attempts = new AtomicInteger();
      LedgerAccount result = Models.updateWithRetry(LedgerAccount.class, acc.id(), 3, current -> {
        if (attempts.incrementAndGet() == 1) {
          // Simulate a concurrent writer modifying the row before our update commits.
          Models.update(current, Values.of(LedgerAccount_.BALANCE, current.balance() + 10L));
        }
        return Values.of(LedgerAccount_.BALANCE, current.balance() + 25L);
      });

      assertThat(attempts.get()).isEqualTo(2);
      assertThat(result.balance()).isEqualTo(85L);
      assertThat(result.version()).isEqualTo(3L);

      AtomicInteger genericAttempts = new AtomicInteger();
      long finalVersion = Models.retryOnConflict(3, () -> {
        LedgerAccount fresh = Models.find(LedgerAccount.class, acc.id());
        if (genericAttempts.incrementAndGet() == 1) {
          Models.update(fresh, Values.of(LedgerAccount_.OWNER, "Grace Hopper"));
        }
        return Models.update(fresh, Values.of(LedgerAccount_.BALANCE, fresh.balance() + 5L)).version();
      });
      assertThat(genericAttempts.get()).isEqualTo(2);
      assertThat(finalVersion).isEqualTo(5L);
    });
  }

  @Test
  void httpEtagAndIfMatchRender409ConflictAutomatically() throws Exception {
    test.run(this::createTables);
    LedgerAccount created = test.call(() -> Models.create(
        LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Linus", LedgerAccount_.BALANCE, 500L)));

    try (Application app = Application.configure()
        .withServices(Database.KEY, ctx -> test.db())
        .withRouting(r -> {
          r.get("/accounts/{id}", req -> {
            LedgerAccount acc = Models.fromRoute(LedgerAccount.class, "id");
            return Models.withEtag(Response.json(acc), acc);
          });
          r.put("/accounts/{id}", req -> {
            LedgerAccount acc = Models.fromRoute(LedgerAccount.class, "id");
            Models.checkIfMatch(acc, req);
            LedgerAccount updated = Models.update(acc, Values.of(LedgerAccount_.BALANCE, 600L));
            return Models.withEtag(Response.json(updated), updated);
          });
        })
        .build()) {
      TestClient http = TestClient.of(app);

      String etag = http.getJson("/accounts/" + created.id())
          .assertOk()
          .assertHeader("ETag", "W/\"" + created.id() + "-v1\"")
          .response()
          .header("ETag");

      // Matching If-Match succeeds and bumps ETag to v2.
      http.withHeader("If-Match", etag)
          .putJson("/accounts/" + created.id(), Map.of())
          .assertOk()
          .assertHeader("ETag", "W/\"" + created.id() + "-v2\"");

      // Re-sending stale v1 ETag returns 409 Conflict automatically.
      http.withHeader("If-Match", etag)
          .putJson("/accounts/" + created.id(), Map.of())
          .assertConflict();
    }
  }

  @Test
  void typedQueryDslSupportsTypedJoinsProjectionsAndBulkUpdates() throws Exception {
    test.run(() -> {
      createTables();
      LedgerAccount ada = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Ada", LedgerAccount_.BALANCE, 100L));
      LedgerAccount grace = Models.create(
          LedgerAccount.class, Values.of(LedgerAccount_.OWNER, "Grace", LedgerAccount_.BALANCE, 300L));
      Models.create(
          LedgerEntry.class,
          Values.of(LedgerEntry_.ACCOUNT_ID, ada.id(), LedgerEntry_.AMOUNT, 50L, LedgerEntry_.MEMO, "deposit"));

      // Type-safe join (localKey & foreignKey checked at compile time for both model & key type).
      List<LedgerAccount> withEntries = Models.query(LedgerAccount.class)
          .join(LedgerEntry.class, LedgerAccount_.id, LedgerEntry_.accountId)
          .get();
      assertThat(withEntries).extracting(LedgerAccount::owner).containsExactly("Ada");

      // Type-safe bulk update with .set() and .incrementBy().
      long changed = Models.query(LedgerAccount.class)
          .where(LedgerAccount_.balance.ge(100L))
          .update(LedgerAccount_.balance.incrementBy(50L));
      assertThat(changed).isEqualTo(2L);

      // Type-safe 3-column projection straight into DTO constructor.
      List<AccountBalanceView> views = Models.query(LedgerAccount.class)
          .orderBy(LedgerAccount_.balance.desc())
          .selectInto(
              AccountBalanceView::new,
              LedgerAccount_.id,
              LedgerAccount_.owner,
              LedgerAccount_.balance);
      assertThat(views).containsExactly(
          new AccountBalanceView(grace.id(), "Grace", 350L),
          new AccountBalanceView(ada.id(), "Ada", 150L));
    });
  }
}
