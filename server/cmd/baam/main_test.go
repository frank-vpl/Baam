package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestEnvFilePreservesLiteralDSN(t *testing.T) {
	p := filepath.Join(t.TempDir(), "config.env")
	content := "BAAM_TEST_DSN=\"user:p$word@tcp(127.0.0.1:3306)/baam?charset=utf8mb4&parseTime=true\"\nBAAM_TEST_UNICODE=\"مدیر\"\n"
	if e := os.WriteFile(p, []byte(content), 0600); e != nil {
		t.Fatal(e)
	}
	t.Setenv("BAAM_TEST_DSN", "")
	t.Setenv("BAAM_TEST_UNICODE", "")
	if e := loadEnv(p); e != nil {
		t.Fatal(e)
	}
	if os.Getenv("BAAM_TEST_DSN") != "user:p$word@tcp(127.0.0.1:3306)/baam?charset=utf8mb4&parseTime=true" || os.Getenv("BAAM_TEST_UNICODE") != "مدیر" {
		t.Fatal("environment values were corrupted")
	}
}
