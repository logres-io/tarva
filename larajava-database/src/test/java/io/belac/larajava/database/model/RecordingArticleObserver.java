package io.belac.larajava.database.model;

import io.belac.larajava.database.Values;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class RecordingArticleObserver implements ModelObserver<SoftArticle> {

  final List<String> log = new ArrayList<>();
  boolean normalizeTitle;
  boolean blockDelete;

  @Override
  public Values creating(Values values) {
    log.add("creating");
    if (normalizeTitle) {
      Object raw = values.get(SoftArticle_.TITLE);
      if (raw instanceof String s) {
        return values.with(SoftArticle_.TITLE, s.strip());
      }
    }
    return values;
  }

  @Override
  public void created(SoftArticle model) {
    log.add("created:" + model.id());
  }

  @Override
  public Values updating(SoftArticle existing, Values changes) {
    log.add("updating:" + existing.id());
    return changes;
  }

  @Override
  public void updated(SoftArticle previous, SoftArticle current) {
    log.add("updated:" + previous.title() + "->" + current.title());
  }

  @Override
  public Values saving(@Nullable SoftArticle previous, Values values) {
    log.add("saving:" + (previous == null ? "new" : previous.id()));
    return values;
  }

  @Override
  public void saved(SoftArticle model) {
    log.add("saved:" + model.id());
  }

  @Override
  public void deleting(SoftArticle model) {
    log.add("deleting:" + model.id());
    if (blockDelete) {
      throw new IllegalStateException("delete vetoed");
    }
  }

  @Override
  public void deleted(SoftArticle model) {
    log.add("deleted:" + model.id());
  }

  @Override
  public void forceDeleting(SoftArticle model) {
    log.add("forceDeleting:" + model.id());
  }

  @Override
  public void forceDeleted(SoftArticle model) {
    log.add("forceDeleted:" + model.id());
  }

  @Override
  public void restoring(SoftArticle model) {
    log.add("restoring:" + model.id());
  }

  @Override
  public void restored(SoftArticle model) {
    log.add("restored:" + model.id());
  }
}
