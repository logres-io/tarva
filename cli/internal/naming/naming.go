// Package naming has the naming rules that the code generators share.
package naming

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"unicode"
)

var uncountable = map[string]bool{
	"equipment": true, "information": true, "rice": true, "money": true, "species": true, "series": true,
	"fish": true, "sheep": true, "data": true,
}

var irregular = map[string]string{
	"person": "people", "child": "children", "man": "men", "woman": "women", "foot": "feet",
	"tooth": "teeth", "mouse": "mice", "goose": "geese", "index": "indices",
}

// WriteNew writes a file that must not exist yet.
func WriteNew(path, content string) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o644)
	if err != nil {
		if errors.Is(err, os.ErrExist) {
			return fmt.Errorf("%s exists already", filepath.Base(path))
		}
		return err
	}
	_, err = f.WriteString(content)
	return errors.Join(err, f.Close())
}

// Snake turns BlogPost, blogPost and blog_post into blog_post, and HTTPLog into http_log.
func Snake(name string) string {
	var b strings.Builder
	runes := []rune(name)
	for i, r := range runes {
		if unicode.IsUpper(r) && i > 0 && runes[i-1] != '_' &&
			(!unicode.IsUpper(runes[i-1]) || (i+1 < len(runes) && unicode.IsLower(runes[i+1]))) {
			b.WriteByte('_')
		}
		b.WriteRune(unicode.ToLower(r))
	}
	return b.String()
}

// Studly turns blog_post into BlogPost.
func Studly(name string) string {
	var b strings.Builder
	for _, part := range strings.Split(name, "_") {
		if part != "" {
			b.WriteString(strings.ToUpper(part[:1]) + part[1:])
		}
	}
	return b.String()
}

// Plural makes the last word plural, by the same rules as Tarva Java.
func Plural(name string) string {
	at := strings.LastIndex(name, "_") + 1
	head, word := name[:at], name[at:]
	switch {
	case word == "" || uncountable[word]:
		return name
	case irregular[word] != "":
		return head + irregular[word]
	}
	for _, end := range []string{"s", "x", "z", "ch", "sh"} {
		if strings.HasSuffix(word, end) {
			return name + "es"
		}
	}
	if n := len(word); n >= 2 && word[n-1] == 'y' && !strings.ContainsRune("aeiou", rune(word[n-2])) {
		return name[:len(name)-1] + "ies"
	}
	return name + "s"
}

// Kebab turns BlogPost into blog-post.
func Kebab(name string) string { return strings.ReplaceAll(Snake(name), "_", "-") }

// Camel turns BlogPost and blog_post into blogPost.
func Camel(name string) string {
	name = Studly(name)
	return strings.ToLower(name[:1]) + name[1:]
}
