package posts

import (
	"go.laravel.com/model"
	"go.laravel.com/web"

	"app/models"
)

func Index(r *web.Request) *web.Response {
	posts, err := model.Query[models.Post]().
		With("user").
		WithCount("comments").
		WhereNotNull("published_at").
		Latest("published_at").
		Paginate(r, r.Page(15))
	if err != nil {
		return web.Fail(err)
	}

	return web.JSON(posts)
}

func Show(r *web.Request) *web.Response {
	post, err := model.FromRoute[models.Post](r, "post")
	if err != nil {
		return web.Fail(err)
	}

	return web.JSON(post)
}
