package scaffold

import (
	"embed"
	"io/fs"
	"path/filepath"
)

// gradleWrapper is the Gradle wrapper of java/, so that a new Java project builds without Gradle
// installed. A test checks that the two match, since go:embed cannot read outside this module.
//
//go:embed wrapper
var gradleWrapper embed.FS

// addGradleWrapper adds the wrapper's scripts, jar and properties to the files of a new project.
func addGradleWrapper(files map[string]string) error {
	root, err := fs.Sub(gradleWrapper, "wrapper")
	if err != nil {
		return err
	}
	return fs.WalkDir(root, ".", func(path string, entry fs.DirEntry, err error) error {
		if err != nil || entry.IsDir() {
			return err
		}
		raw, err := fs.ReadFile(root, path)
		if err != nil {
			return err
		}
		files[filepath.FromSlash(path)] = string(raw)
		return nil
	})
}
