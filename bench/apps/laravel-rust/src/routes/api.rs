use laravel::prelude::*;
use serde_json::json;

use crate::http::handlers::{echo, posts};

pub fn routes(route: &mut Router) {
    route.get("/version", async || Json(json!({ "laravel": laravel::VERSION })));

    route.get("/text", async || "Hello World");
    route.get("/json", async || Json(json!({ "message": "Hello World" })));
    route.get("/echo/{name}/{number}", echo::show);

    route.get("/posts", posts::index);
    route.get("/posts/{post}", posts::show);
    route.post("/posts/{post}/comments", posts::comments::store);
}
