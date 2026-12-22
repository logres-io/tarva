package main

import (
	"context"
	"errors"
	"net/http"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"seroni.logres.io/go/database"
	"seroni.logres.io/go/fw"
	"seroni.logres.io/go/httpfw"
)

type userDTO struct {
	ID        int64     `json:"id"`
	Name      string    `json:"name"`
	Email     string    `json:"email"`
	CreatedAt time.Time `json:"created_at"`
	UpdatedAt time.Time `json:"updated_at"`
}

type postDTO struct {
	ID              int64      `json:"id"`
	UserID          int64      `json:"user_id"`
	Title           string     `json:"title"`
	Body            string     `json:"body"`
	PublishedAt     *time.Time `json:"published_at"`
	LastCommentedAt *time.Time `json:"last_commented_at"`
	CreatedAt       time.Time  `json:"created_at"`
	UpdatedAt       time.Time  `json:"updated_at"`
}

type postListItemDTO struct {
	ID              int64      `json:"id"`
	UserID          int64      `json:"user_id"`
	Title           string     `json:"title"`
	Body            string     `json:"body"`
	PublishedAt     *time.Time `json:"published_at"`
	LastCommentedAt *time.Time `json:"last_commented_at"`
	CreatedAt       time.Time  `json:"created_at"`
	UpdatedAt       time.Time  `json:"updated_at"`
	User            *userDTO   `json:"user"`
	CommentsCount   int64      `json:"comments_count"`
}

type paginatedPostsDTO struct {
	Data        []postListItemDTO `json:"data"`
	CurrentPage int               `json:"current_page"`
	PerPage     int               `json:"per_page"`
	Total       int64             `json:"total"`
	LastPage    int               `json:"last_page"`
	From        *int              `json:"from"`
	To          *int              `json:"to"`
}

type commentDTO struct {
	ID        int64     `json:"id"`
	PostID    int64     `json:"post_id"`
	UserID    int64     `json:"user_id"`
	Body      string    `json:"body"`
	CreatedAt time.Time `json:"created_at"`
	UpdatedAt time.Time `json:"updated_at"`
}

type storeCommentReq struct {
	Body   string `json:"body"`
	UserID int64  `json:"user_id"`
}

type validationEnvelope struct {
	Message string              `json:"message"`
	Errors  map[string][]string `json:"errors"`
}

func main() {
	app := fw.New("seroni-bench")
	dbDecl := database.Declare(app)
	webDecl := httpfw.Declare(app)

	code := app.Launch(context.Background(), nil, func(ctx context.Context, b *fw.Boot) (fw.Serve, error) {
		dbs, err := database.Connect(ctx, b, dbDecl)
		if err != nil {
			return nil, err
		}
		db, err := dbs.RequireDefault()
		if err != nil {
			return nil, err
		}
		pool := db.Pool()

		routes := httpfw.NewRoutes("api")
		registerRoutes(routes, pool)

		return httpfw.NewServer(b, webDecl, []*httpfw.Routes{routes})
	})
	os.Exit(code)
}

func registerRoutes(routes *httpfw.Routes, pool *pgxpool.Pool) {
	routes.Handle("GET /api/text", func(w http.ResponseWriter, _ *http.Request) error {
		httpfw.Text(w, http.StatusOK, "Hello World")
		return nil
	})

	routes.Handle("GET /api/json", func(w http.ResponseWriter, _ *http.Request) error {
		return httpfw.JSON(w, http.StatusOK, map[string]string{"message": "Hello World"})
	})

	routes.Handle("GET /api/echo/{name}/{number}", func(w http.ResponseWriter, r *http.Request) error {
		name := r.PathValue("name")
		numStr := r.PathValue("number")
		if numStr == "" {
			return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "not found")
		}
		for i := 0; i < len(numStr); i++ {
			if numStr[i] < '0' || numStr[i] > '9' {
				return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "not found")
			}
		}
		httpfw.Text(w, http.StatusOK, "name="+name+" number="+numStr)
		return nil
	})

	routes.Handle("GET /api/posts", func(w http.ResponseWriter, r *http.Request) error {
		page := 1
		if raw, ok, err := httpfw.QueryValue(r, "page"); err == nil && ok {
			if n, err := strconv.Atoi(raw); err == nil && n > 0 {
				page = n
			}
		}
		const perPage = 15
		offset := (page - 1) * perPage
		ctx := r.Context()

		var total int64
		if err := pool.QueryRow(ctx, `SELECT COUNT(*) FROM posts WHERE published_at IS NOT NULL`).Scan(&total); err != nil {
			return err
		}

		rows, err := pool.Query(ctx, `
			SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at
			FROM posts
			WHERE published_at IS NOT NULL
			ORDER BY published_at DESC
			LIMIT $1 OFFSET $2`, perPage, offset)
		if err != nil {
			return err
		}
		defer rows.Close()

		items := make([]postListItemDTO, 0, perPage)
		postIDs := make([]int64, 0, perPage)
		userIDSet := make(map[int64]struct{}, perPage)
		userIDs := make([]int64, 0, perPage)

		for rows.Next() {
			var p postListItemDTO
			if err := rows.Scan(
				&p.ID, &p.UserID, &p.Title, &p.Body,
				&p.PublishedAt, &p.LastCommentedAt, &p.CreatedAt, &p.UpdatedAt,
			); err != nil {
				return err
			}
			items = append(items, p)
			postIDs = append(postIDs, p.ID)
			if _, seen := userIDSet[p.UserID]; !seen {
				userIDSet[p.UserID] = struct{}{}
				userIDs = append(userIDs, p.UserID)
			}
		}
		if err := rows.Err(); err != nil {
			return err
		}

		if len(items) > 0 {
			uRows, err := pool.Query(ctx, `
				SELECT id, name, email, created_at, updated_at
				FROM users
				WHERE id = ANY($1)`, userIDs)
			if err != nil {
				return err
			}
			usersByID := make(map[int64]*userDTO, len(userIDs))
			for uRows.Next() {
				u := new(userDTO)
				if err := uRows.Scan(&u.ID, &u.Name, &u.Email, &u.CreatedAt, &u.UpdatedAt); err != nil {
					uRows.Close()
					return err
				}
				usersByID[u.ID] = u
			}
			uErr := uRows.Err()
			uRows.Close()
			if uErr != nil {
				return uErr
			}

			cRows, err := pool.Query(ctx, `
				SELECT post_id, COUNT(*)
				FROM comments
				WHERE post_id = ANY($1)
				GROUP BY post_id`, postIDs)
			if err != nil {
				return err
			}
			counts := make(map[int64]int64, len(postIDs))
			for cRows.Next() {
				var pid, cnt int64
				if err := cRows.Scan(&pid, &cnt); err != nil {
					cRows.Close()
					return err
				}
				counts[pid] = cnt
			}
			cErr := cRows.Err()
			cRows.Close()
			if cErr != nil {
				return cErr
			}

			for i := range items {
				items[i].User = usersByID[items[i].UserID]
				items[i].CommentsCount = counts[items[i].ID]
			}
		}

		lastPage := int((total + perPage - 1) / perPage)
		if lastPage < 1 {
			lastPage = 1
		}
		var from, to *int
		if len(items) > 0 {
			f := offset + 1
			t := offset + len(items)
			from, to = &f, &t
		}

		return httpfw.JSON(w, http.StatusOK, paginatedPostsDTO{
			Data:        items,
			CurrentPage: page,
			PerPage:     perPage,
			Total:       total,
			LastPage:    lastPage,
			From:        from,
			To:          to,
		})
	})

	routes.Handle("GET /api/posts/{post}", func(w http.ResponseWriter, r *http.Request) error {
		id, err := strconv.ParseInt(r.PathValue("post"), 10, 64)
		if err != nil || id <= 0 {
			return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "Post not found.")
		}
		var p postDTO
		err = pool.QueryRow(r.Context(), `
			SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at
			FROM posts
			WHERE id = $1`, id).Scan(
			&p.ID, &p.UserID, &p.Title, &p.Body,
			&p.PublishedAt, &p.LastCommentedAt, &p.CreatedAt, &p.UpdatedAt,
		)
		if errors.Is(err, pgx.ErrNoRows) {
			return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "Post not found.")
		}
		if err != nil {
			return err
		}
		return httpfw.JSON(w, http.StatusOK, p)
	})

	routes.Handle("POST /api/posts/{post}/comments", func(w http.ResponseWriter, r *http.Request) error {
		postID, err := strconv.ParseInt(r.PathValue("post"), 10, 64)
		if err != nil || postID <= 0 {
			return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "Post not found.")
		}
		ctx := r.Context()

		var exists bool
		if err := pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM posts WHERE id = $1)`, postID).Scan(&exists); err != nil {
			return err
		}
		if !exists {
			return httpfw.NewError(http.StatusNotFound, "NOT_FOUND", "Post not found.")
		}

		in, err := httpfw.DecodeJSON[storeCommentReq](r)
		if err != nil {
			return err
		}

		errs := map[string][]string{}
		body := strings.TrimSpace(in.Body)
		if body == "" {
			errs["body"] = []string{"The body field is required."}
		}
		if in.UserID <= 0 {
			errs["user_id"] = []string{"The user_id field is required."}
		} else {
			var userExists bool
			if err := pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM users WHERE id = $1)`, in.UserID).Scan(&userExists); err != nil {
				return err
			}
			if !userExists {
				errs["user_id"] = []string{"The selected user_id is invalid."}
			}
		}
		if len(errs) > 0 {
			return httpfw.JSON(w, http.StatusUnprocessableEntity, validationEnvelope{
				Message: "The given data was invalid.",
				Errors:  errs,
			})
		}

		now := time.Now().UTC().Truncate(time.Second)
		tx, err := pool.Begin(ctx)
		if err != nil {
			return err
		}
		defer tx.Rollback(ctx)

		var created commentDTO
		err = tx.QueryRow(ctx, `
			INSERT INTO comments (post_id, user_id, body, created_at, updated_at)
			VALUES ($1, $2, $3, $4, $5)
			RETURNING id, post_id, user_id, body, created_at, updated_at`,
			postID, in.UserID, body, now, now,
		).Scan(&created.ID, &created.PostID, &created.UserID, &created.Body, &created.CreatedAt, &created.UpdatedAt)
		if err != nil {
			return err
		}

		if _, err := tx.Exec(ctx, `UPDATE posts SET last_commented_at = $1, updated_at = $1 WHERE id = $2`, now, postID); err != nil {
			return err
		}
		if err := tx.Commit(ctx); err != nil {
			return err
		}

		return httpfw.JSON(w, http.StatusCreated, created)
	})
}
