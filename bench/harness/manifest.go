package main

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
)

// Manifest is an app's bench.json: how to build, start and size it.
type Manifest struct {
	Name      string            `json:"name"`
	Versions  string            `json:"versions"`
	Port      int               `json:"port"`
	Database  string            `json:"database"`
	Clean     [][]string        `json:"clean"`
	Build     [][]string        `json:"build"`
	Setup     [][]string        `json:"setup"`
	Start     []string          `json:"start"`
	Env       map[string]string `json:"env"`
	Artifacts []string          `json:"artifacts"`
	Notes     string            `json:"notes"`
	// Image makes this a containerised app: Start is the command run inside the image, on the
	// CPUs the harness was told to pin apps to. DockerArgs are extra `docker run` arguments.
	// In Env, ${PG_HOST} and ${PG_PORT} stand for PostgreSQL as a container sees it.
	Image      string   `json:"image"`
	DockerArgs []string `json:"docker_args"`
	// RandomKeys names environment variables that get a fresh `base64:` 32-byte key each run, so
	// no application key is ever written to the repository.
	RandomKeys []string `json:"random_keys"`

	dir string
}

func loadManifest(path string) (*Manifest, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var m Manifest
	if err := json.Unmarshal(raw, &m); err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	if m.Name == "" || m.Port == 0 || m.Database == "" || len(m.Start) == 0 {
		return nil, fmt.Errorf("%s: name, port, database and start are required", path)
	}
	abs, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	m.dir = filepath.Dir(abs)
	if m.Env == nil {
		m.Env = map[string]string{}
	}
	for _, name := range m.RandomKeys {
		key := make([]byte, 32)
		if _, err := rand.Read(key); err != nil {
			return nil, err
		}
		m.Env[name] = "base64:" + base64.StdEncoding.EncodeToString(key)
	}
	return &m, nil
}

func (m *Manifest) environ() []string {
	env := os.Environ()
	for k, v := range m.Env {
		if m.Image != "" {
			v = expand(v)
		}
		env = append(env, k+"="+v)
	}
	return env
}

// publicEnv is the environment as recorded in the results: generated keys are left out.
func (m *Manifest) publicEnv() map[string]string {
	env := map[string]string{}
	for k, v := range m.Env {
		env[k] = v
	}
	for _, name := range m.RandomKeys {
		env[name] = "(generated per run)"
	}
	return env
}

func (m *Manifest) baseURL() string {
	return fmt.Sprintf("http://127.0.0.1:%d", m.Port)
}

// artifactBytes is the total size of the files that would be deployed.
func (m *Manifest) artifactBytes() (int64, error) {
	var total int64
	for _, rel := range m.Artifacts {
		root := filepath.Join(m.dir, rel)
		err := filepath.Walk(root, func(_ string, info os.FileInfo, err error) error {
			if err != nil {
				return err
			}
			if info.Mode().IsRegular() {
				total += info.Size()
			}
			return nil
		})
		if err != nil {
			return 0, fmt.Errorf("artifact %s: %w", rel, err)
		}
	}
	return total, nil
}
