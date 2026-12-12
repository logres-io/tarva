package routes

import (
	laravel "go.laravel.com"
	"go.laravel.com/config"
	"go.laravel.com/routing"
	"go.laravel.com/web"

	"app/handlers/comments"
	"app/handlers/posts"
)

func API(route *routing.Router, cfg *config.Config) {
	route.Get("/version", version)

	route.Get("/text", text)
	route.Get("/json", message)
	route.Get("/echo/{name}/{number}", echo).Where("number", routing.Number)

	route.Get("/posts", posts.Index)
	route.Get("/posts/{post}", posts.Show)
	route.Post("/posts/{post}/comments", comments.Store)
}

func version(*web.Request) *web.Response {
	return web.JSON(map[string]string{"laravel": laravel.Version})
}

func text(*web.Request) *web.Response {
	return web.Text("Hello World")
}

func message(*web.Request) *web.Response {
	return web.JSON(map[string]string{"message": "Hello World"})
}

func echo(r *web.Request) *web.Response {
	return web.Text("name=" + r.PathValue("name") + " number=" + r.PathValue("number"))
}
