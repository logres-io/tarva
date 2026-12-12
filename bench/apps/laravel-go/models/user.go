package models

import (
	"context"
	"strconv"
	"time"

	"go.laravel.com/auth"
)

type User struct {
	ID        int64     `json:"id"`
	Name      string    `json:"name"`
	Email     string    `json:"email"`
	CreatedAt time.Time `json:"created_at"`
	UpdatedAt time.Time `json:"updated_at"`
}

func (u User) AuthIdentifier() string {
	return strconv.FormatInt(u.ID, 10)
}

func (u User) AuthPassword() string {
	return ""
}

func (u User) AuthRememberToken() string {
	return ""
}

func CurrentUser(ctx context.Context) *User {
	return auth.User[User](ctx)
}
