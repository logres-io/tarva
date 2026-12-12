package io.belac.larajava.database.query;

import java.util.List;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// The rows of a query, read one page at a time by key, for `lazyById`. A page is fetched
/// only when the previous one is used up; no connection is held between pages.
final class PageSpliterator<T extends @Nullable Object>
    extends Spliterators.AbstractSpliterator<T> {

  private final Query query;
  private final KeyedMapper<T> mapper;
  private final String column;
  private final int size;
  private List<T> page = List.of();
  private int position;
  private boolean started;
  private boolean done;

  PageSpliterator(Query query, KeyedMapper<T> mapper, String column, int size) {
    super(Long.MAX_VALUE, Spliterator.ORDERED);
    this.query = query;
    this.mapper = mapper;
    this.column = column;
    this.size = size;
  }

  @Override
  public boolean tryAdvance(Consumer<? super T> action) {
    while (position >= page.size()) {
      if (done) {
        return false;
      }
      page = query.page(mapper, column, size, !started);
      started = true;
      position = 0;
      done = page.size() < size;
    }
    action.accept(page.get(position++));
    return true;
  }
}
