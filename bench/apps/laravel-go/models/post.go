package models

import "time"

type Post struct {
	ID              int64      `json:"id"`
	UserID          int64      `json:"user_id"`
	Title           string     `json:"title"`
	Body            string     `json:"body"`
	PublishedAt     *time.Time `json:"published_at"`
	LastCommentedAt *time.Time `json:"last_commented_at"`
	CreatedAt       time.Time  `json:"created_at"`
	UpdatedAt       time.Time  `json:"updated_at"`

	User          *User     `json:"user,omitzero" model:"belongs_to"`
	Comments      []Comment `json:"comments,omitzero" model:"has_many"`
	CommentsCount *int      `json:"comments_count,omitzero" model:"count"`
}
