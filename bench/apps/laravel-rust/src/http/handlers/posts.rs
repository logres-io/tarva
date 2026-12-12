pub mod comments;

use laravel::pagination::Paginator;
use laravel::prelude::*;

use crate::models::Post;

pub async fn index() -> laravel::Result<Json<Paginator<Post>>> {
    let posts = Post::query()
        .filter(Post::published_at.is_not_null())
        .order_by(Post::published_at.desc())
        .with(Post::user)
        .with_count(Post::comments)
        .paginate(15)
        .await?;

    Ok(Json(posts))
}

pub async fn show(post: Post) -> Json<Post> {
    Json(post)
}
