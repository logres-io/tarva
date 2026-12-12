import io.belac.larajava.ValueBased;
import io.belac.larajava.database.model.Model;
@Model(table = "posts")
@ValueBased
public record ProbePost(long id, long userId, String title, long votes) {}
