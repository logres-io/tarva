import dev.tarva.ValueBased;
import dev.tarva.database.model.Model;
@Model(table = "posts")
@ValueBased
public record ProbePost(long id, long userId, String title, long votes) {}
