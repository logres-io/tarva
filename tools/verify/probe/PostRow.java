import dev.seroni.ValueBased;
@ValueBased
public record PostRow(long id, long userId, String title, long votes) {}
