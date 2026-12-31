package main

import (
	"baam/internal/app"
	"bufio"
	"context"
	"crypto/rand"
	"encoding/base64"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
)

var version = "dev"

func loadEnv(path string) error {
	f, e := os.Open(path)
	if e != nil {
		return e
	}
	defer f.Close()
	s := bufio.NewScanner(f)
	for s.Scan() {
		line := strings.TrimSpace(s.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		parts := strings.SplitN(line, "=", 2)
		if len(parts) != 2 {
			return fmt.Errorf("invalid environment line")
		}
		k, v := strings.TrimSpace(parts[0]), strings.TrimSpace(parts[1])
		if strings.HasPrefix(v, "\"") {
			v, e = strconv.Unquote(v)
			if e != nil {
				return e
			}
		}
		if e = os.Setenv(k, v); e != nil {
			return e
		}
	}
	return s.Err()
}
func main() {
	args := os.Args[1:]
	if len(args) >= 2 && args[0] == "--env-file" {
		if e := loadEnv(args[1]); e != nil {
			log.Fatal(e)
		}
		args = args[2:]
	}
	command := "serve"
	if len(args) > 0 {
		command = args[0]
	}
	if command == "keygen" {
		b := make([]byte, 32)
		if _, e := rand.Read(b); e != nil {
			log.Fatal(e)
		}
		fmt.Println(base64.StdEncoding.EncodeToString(b))
		return
	}
	if command == "version" {
		fmt.Println(version)
		return
	}
	a, e := app.Open(app.Env())
	if e != nil {
		log.Fatal(e)
	}
	switch command {
	case "migrate":
		e = a.Migrate()
	case "admin":
		fs := flag.NewFlagSet("admin", flag.ExitOnError)
		email := fs.String("email", "", "admin email")
		username := fs.String("username", "admin", "public username")
		name := fs.String("name", "مدیر", "display name")
		fs.Parse(args[1:])
		password := os.Getenv("BAAM_ADMIN_PASSWORD")
		if password == "" {
			fmt.Fprintln(os.Stderr, "Enter password on stdin (at least 10 characters):")
			s := bufio.NewScanner(os.Stdin)
			if !s.Scan() {
				log.Fatal("password required")
			}
			password = strings.TrimSpace(s.Text())
		}
		e = a.Migrate()
		if e == nil {
			e = a.CreateAdmin(*email, *username, *name, password)
		}
	case "serve":
		ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
		defer stop()
		e = a.Run(ctx)
	default:
		log.Fatal("commands: keygen, version, migrate, admin, serve")
	}
	if e != nil {
		log.Fatal(e)
	}
}
