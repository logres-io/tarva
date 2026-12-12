package comments

import (
	"context"

	"go.laravel.com/date"
	"go.laravel.com/db"
	"go.laravel.com/model"
	"go.laravel.com/validation"
	"go.laravel.com/validation/rule"
	"go.laravel.com/web"

	"app/models"
)

type StoreComment struct {
	Body   string `json:"body"`
	UserID int64  `json:"user_id"`
}

func (f *StoreComment) Rules() validation.Rules {
	return validation.For(f,
		rule.Field(&f.Body, rule.Required),
		rule.Field(&f.UserID, rule.Required, model.Exists[models.User]()),
	)
}

func Store(r *web.Request) *web.Response {
	post, err := model.FromRoute[models.Post](r, "post")
	if err != nil {
		return web.Fail(err)
	}

	form, err := r.Validate[StoreComment]()
	if err != nil {
		return web.Fail(err)
	}

	comment, err := db.TransactionValue(r, func(ctx context.Context) (models.Comment, error) {
		comment := models.Comment{UserID: form.UserID, Body: form.Body}
		if err := model.CreateRelated(ctx, &post, "comments", &comment); err != nil {
			return comment, err
		}

		return comment, model.Update(ctx, &post, db.Values{"last_commented_at": date.Now(ctx)})
	})
	if err != nil {
		return web.Fail(err)
	}

	return web.Created(comment)
}
