package main

import (
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
)

type User struct{ Salt, Hash string }
type Post struct {
	ID, User, Caption string
	Likes             map[string]bool
	Comments          []string
}

var (
	mu       sync.Mutex
	users    = map[string]User{}
	posts    []*Post
	sessions = map[string]string{}
)

func random() string { b := make([]byte, 16); rand.Read(b); return hex.EncodeToString(b) }
func hash(p, s string) string {
	k, _ := pbkdf2.Key(sha256.New, p, []byte(s), 600000, 32)
	return hex.EncodeToString(k)
}
func persist() {
	b, _ := json.Marshal(map[string]any{"users": users, "posts": posts})
	if err := os.WriteFile("data/db.json", b, 0600); err != nil {
		log.Println(err)
	}
}

func auth(w http.ResponseWriter, r *http.Request) {
	name, pass := strings.ToLower(r.FormValue("user")), r.FormValue("pass")
	if len(name) < 3 || len(name) > 20 || len(pass) < 8 {
		http.Error(w, "Nama 3-20 huruf, password minimal 8", 400)
		return
	}
	mu.Lock()
	defer mu.Unlock()
	u, ok := users[name]
	if r.URL.Path == "/register" {
		if ok {
			http.Error(w, "Nama sudah dipakai", 409)
			return
		}
		s := random()
		users[name] = User{s, hash(pass, s)}
		persist()
	} else if !ok || subtle.ConstantTimeCompare([]byte(u.Hash), []byte(hash(pass, u.Salt))) != 1 {
		http.Error(w, "Nama atau password salah", 401)
		return
	}
	t := random()
	sessions[t] = name
	io.WriteString(w, t)
}

func who(r *http.Request) string {
	mu.Lock()
	defer mu.Unlock()
	return sessions[r.Header.Get("Authorization")]
}

func upload(w http.ResponseWriter, r *http.Request) {
	name := who(r)
	if name == "" {
		http.Error(w, "Masuk dulu", 401)
		return
	}
	id := random()
	path := filepath.Join("data/v", id)
	f, err := os.Create(path)
	if err != nil {
		http.Error(w, "Gagal menyimpan", 500)
		return
	}
	_, err = io.Copy(f, http.MaxBytesReader(w, r.Body, 50<<20))
	f.Close()
	if err != nil {
		os.Remove(path)
		http.Error(w, "Maksimal 50 MB", 413)
		return
	}
	mu.Lock()
	defer mu.Unlock()
	posts = append(posts, &Post{ID: id, User: name, Caption: r.URL.Query().Get("caption"), Likes: map[string]bool{}})
	persist()
}

func action(w http.ResponseWriter, r *http.Request) {
	name := who(r)
	if name == "" {
		http.Error(w, "Masuk dulu", 401)
		return
	}
	text := r.FormValue("text")
	mu.Lock()
	defer mu.Unlock()
	for _, p := range posts {
		if p.ID == r.FormValue("id") {
			if r.URL.Path == "/like" {
				if p.Likes[name] {
					delete(p.Likes, name)
				} else {
					p.Likes[name] = true
				}
			} else if text != "" && len(text) <= 300 {
				p.Comments = append(p.Comments, name+": "+text)
			}
			persist()
			return
		}
	}
	http.NotFound(w, r)
}

func main() {
	os.MkdirAll("data/v", 0700)
	if b, err := os.ReadFile("data/db.json"); err == nil {
		var d struct {
			Users map[string]User `json:"users"`
			Posts []*Post         `json:"posts"`
		}
		if err := json.Unmarshal(b, &d); err != nil {
			log.Fatal(err)
		}
		users, posts = d.Users, d.Posts
	}
	http.HandleFunc("POST /register", auth)
	http.HandleFunc("POST /login", auth)
	http.HandleFunc("POST /upload", upload)
	http.HandleFunc("POST /like", action)
	http.HandleFunc("POST /comment", action)
	http.HandleFunc("GET /feed", func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		defer mu.Unlock()
		json.NewEncoder(w).Encode(posts)
	})
	http.HandleFunc("GET /v/{id}", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "video/mp4")
		http.ServeFile(w, r, filepath.Join("data/v", filepath.Base(r.PathValue("id"))))
	})
	port := os.Getenv("PORT")
	if port == "" {
		port = "8080"
	}
	log.Fatal(http.ListenAndServe(":"+port, nil))
}
