package io.belac.larajava.database.model;

import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;

/// Translates typed [Predicate] trees into [ModelQuery] clauses.
final class Predicates {

  private Predicates() {}

  static <M> void apply(ModelQuery<M> target, Predicate<M> predicate, InstantSource clock) {
    apply(target, predicate, clock, false, false);
  }

  private static <M> void apply(
      ModelQuery<M> target,
      Predicate<M> predicate,
      InstantSource clock,
      boolean negated,
      boolean asOr) {
    switch (predicate) {
      case NotPredicate<M> not -> apply(target, not.inner(), clock, !negated, asOr);
      case AndPredicate<M> and -> {
        if (negated) {
          // !(A && B) == (!A || !B)
          applyGroup(target, asOr, g -> {
            apply(g, and.left(), clock, true, false);
            apply(g, and.right(), clock, true, true);
          });
        } else if (asOr) {
          target.orWhereGroup(g -> {
            apply(g, and.left(), clock, false, false);
            apply(g, and.right(), clock, false, false);
          });
        } else {
          apply(target, and.left(), clock, false, false);
          apply(target, and.right(), clock, false, false);
        }
      }
      case OrPredicate<M> or -> {
        if (negated) {
          // !(A || B) == (!A && !B)
          applyGroup(target, asOr, g -> {
            apply(g, or.left(), clock, true, false);
            apply(g, or.right(), clock, true, false);
          });
        } else {
          applyGroup(target, asOr, g -> {
            apply(g, or.left(), clock, false, false);
            apply(g, or.right(), clock, false, true);
          });
        }
      }
      case ComparePredicate<M> cmp -> {
        String op = negated ? invertOp(cmp.operator()) : cmp.operator();
        if (asOr) {
          target.orWhere(cmp.column(), op, cmp.value());
        } else {
          target.where(cmp.column(), op, cmp.value());
        }
      }
      case ColumnComparePredicate<M> cmp -> {
        String op = negated ? invertOp(cmp.operator()) : cmp.operator();
        applyGroup(target, asOr, g -> g.whereColumn(cmp.leftColumn(), op, cmp.rightColumn()));
      }
      case InPredicate<M> in -> {
        boolean isNot = negated ^ in.negated();
        applyGroup(target, asOr, g -> {
          if (isNot) {
            g.whereNotIn(in.column(), in.values());
          } else {
            g.whereIn(in.column(), in.values());
          }
        });
      }
      case BetweenPredicate<M> between -> {
        if (negated) {
          applyGroup(target, asOr, g -> {
            g.whereLt(between.column(), between.low());
            g.orWhereGt(between.column(), between.high());
          });
        } else {
          applyGroup(target, asOr, g -> g.whereBetween(between.column(), between.low(), between.high()));
        }
      }
      case NullPredicate<M> nil -> {
        boolean isNot = negated ^ nil.negated();
        applyGroup(target, asOr, g -> {
          if (isNot) {
            g.whereNotNull(nil.column());
          } else {
            g.whereNull(nil.column());
          }
        });
      }
      case LikePredicate<M> like -> {
        boolean isNot = negated ^ like.negated();
        applyGroup(target, asOr, g -> {
          if (isNot) {
            g.whereNotLike(like.column(), like.pattern(), like.caseSensitive());
          } else {
            g.whereLike(like.column(), like.pattern(), like.caseSensitive());
          }
        });
      }
      case TemporalPredicate<M> temporal -> applyTemporal(target, temporal, clock, negated, asOr);
    }
  }

  private static <M> void applyTemporal(
      ModelQuery<M> target,
      TemporalPredicate<M> temporal,
      InstantSource clock,
      boolean negated,
      boolean asOr) {
    Instant now = clock.instant();
    LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
    Instant startOfToday = today.atStartOfDay(ZoneOffset.UTC).toInstant();
    Instant startOfTomorrow = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    switch (temporal.kind()) {
      case PAST -> apply(target, new ComparePredicate<>(temporal.column(), "<", now), clock, negated, asOr);
      case FUTURE -> apply(target, new ComparePredicate<>(temporal.column(), ">", now), clock, negated, asOr);
      case BEFORE_TODAY -> apply(
          target, new ComparePredicate<>(temporal.column(), "<", startOfToday), clock, negated, asOr);
      case AFTER_TODAY -> apply(
          target, new ComparePredicate<>(temporal.column(), ">=", startOfTomorrow), clock, negated, asOr);
      case TODAY -> {
        if (negated) {
          applyGroup(target, asOr, g -> {
            g.whereLt(temporal.column(), startOfToday);
            g.orWhereGe(temporal.column(), startOfTomorrow);
          });
        } else {
          applyGroup(target, asOr, g -> {
            g.whereGe(temporal.column(), startOfToday);
            g.whereLt(temporal.column(), startOfTomorrow);
          });
        }
      }
    }
  }

  private static <M> void applyGroup(
      ModelQuery<M> target, boolean asOr, java.util.function.Consumer<ModelQuery<M>> body) {
    if (asOr) {
      target.orWhereGroup(body);
    } else {
      target.whereGroup(body);
    }
  }

  private static String invertOp(String op) {
    return switch (op) {
      case "=" -> "!=";
      case "!=", "<>" -> "=";
      case "<" -> ">=";
      case "<=" -> ">";
      case ">" -> "<=";
      case ">=" -> "<";
      default -> throw new IllegalArgumentException("cannot negate operator '" + op + "'");
    };
  }
}
