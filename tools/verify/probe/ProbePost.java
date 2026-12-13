import dev.seroni.ValueBased;
import dev.seroni.database.model.Model;
@Model(table = "posts")
@ValueBased
public record ProbePost(long id, long userId, String title, long votes) {}
