use laravel::db;
use laravel::http::Created;
use laravel::model::{create, update};
use laravel::prelude::*;

use crate::models::{Comment, Post, User};

#[laravel::input(fills = Comment)]
#[validate(anyone)]
pub struct NewComment {
    #[validate(required)]
    pub body: String,
    #[validate(required, exists(User::id))]
    pub user_id: u64,
}

pub async fn store(mut post: Post, Valid(input): Valid<NewComment>) -> laravel::Result<Created<Comment>> {
    let comment = db::transaction(async |_| {
        let comment = create!(post.comments() { ..input }).await?;

        update!(post {
            last_commented_at: laravel::now()
        })
        .await?;

        Ok(comment)
    })
    .await?;

    Ok(Created(comment))
}
