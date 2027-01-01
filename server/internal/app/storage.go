package app

import (
	"bufio"
	"bytes"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

// StorageConfig is one file-storage backend. Secrets live only inside the
// sealed (AES-GCM, master-key) Setting row and are never returned by the API.
type StorageConfig struct {
	ID        string `json:"id"`
	Type      string `json:"type"` // local | ftp | s3
	Host      string `json:"host,omitempty"`
	Port      int    `json:"port,omitempty"`
	Username  string `json:"username,omitempty"`
	Password  string `json:"password,omitempty"`
	Directory string `json:"directory,omitempty"`
	UseTLS    bool   `json:"use_tls,omitempty"`
	Endpoint  string `json:"endpoint,omitempty"`
	Region    string `json:"region,omitempty"`
	Bucket    string `json:"bucket,omitempty"`
	AccessKey string `json:"access_key,omitempty"`
	SecretKey string `json:"secret_key,omitempty"`
	Prefix    string `json:"prefix,omitempty"`
	PathStyle bool   `json:"path_style,omitempty"`
}

type storageSettings struct {
	Current string          `json:"current"`
	Configs []StorageConfig `json:"configs"`
}

func (a *App) loadStorage() storageSettings {
	var s Setting
	if a.DB.First(&s, 3).Error != nil || s.Value == "" {
		return storageSettings{Current: "local", Configs: []StorageConfig{{ID: "local", Type: "local"}}}
	}
	var v storageSettings
	if json.Unmarshal([]byte(a.unseal(s.Value)), &v) != nil || len(v.Configs) == 0 {
		return storageSettings{Current: "local", Configs: []StorageConfig{{ID: "local", Type: "local"}}}
	}
	return v
}

func (a *App) saveStorage(v storageSettings) {
	sealed := a.seal(jsonString(v))
	check(a.DB.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "id"}}, DoUpdates: clause.AssignmentColumns([]string{"value"})}).Create(&Setting{ID: 3, Value: sealed}).Error)
}

func (v storageSettings) byID(id string) (StorageConfig, bool) {
	if id == "" || id == "local" {
		return StorageConfig{ID: "local", Type: "local"}, true
	}
	for _, c := range v.Configs {
		if c.ID == id {
			return c, true
		}
	}
	return StorageConfig{}, false
}

func (a *App) currentStorage() StorageConfig {
	v := a.loadStorage()
	if c, ok := v.byID(v.Current); ok {
		return c
	}
	return StorageConfig{ID: "local", Type: "local"}
}

func maskedStorage(c StorageConfig) map[string]any {
	return map[string]any{
		"id": c.ID, "type": c.Type, "host": c.Host, "port": c.Port, "username": c.Username,
		"password_set": c.Password != "", "directory": c.Directory, "use_tls": c.UseTLS,
		"endpoint": c.Endpoint, "region": c.Region, "bucket": c.Bucket,
		"access_key": c.AccessKey, "secret_key_set": c.SecretKey != "",
		"prefix": c.Prefix, "path_style": c.PathStyle,
	}
}

func (a *App) getStorageSetting(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.settings")
	respond(w, 200, maskedStorage(a.currentStorage()))
}

func (a *App) putStorageSetting(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.settings")
	var b StorageConfig
	decode(r, &b)
	b.Type = strings.ToLower(strings.TrimSpace(b.Type))
	if !contains([]string{"local", "ftp", "s3"}, b.Type) {
		fail(400, "invalid storage type")
	}
	v := a.loadStorage()
	current, _ := v.byID(v.Current)
	// Blank secret fields keep the stored secret for the same backend type.
	if b.Password == "" && current.Type == b.Type {
		b.Password = current.Password
	}
	if b.SecretKey == "" && current.Type == b.Type {
		b.SecretKey = current.SecretKey
	}
	if b.Type == "ftp" {
		b.Host = strings.TrimSpace(b.Host)
		if b.Host == "" || b.Username == "" {
			fail(400, "invalid storage configuration")
		}
		if b.Port == 0 {
			b.Port = 21
		}
		if b.Port < 1 || b.Port > 65535 {
			fail(400, "invalid storage configuration")
		}
	}
	if b.Type == "s3" {
		if b.Endpoint == "" {
			b.Endpoint = "https://s3.amazonaws.com"
		}
		if b.Region == "" {
			b.Region = "us-east-1"
		}
		u2, e := url.Parse(b.Endpoint)
		if e != nil || (u2.Scheme != "https" && u2.Scheme != "http") || u2.Host == "" || b.Bucket == "" || b.AccessKey == "" || b.SecretKey == "" {
			fail(400, "invalid storage configuration")
		}
		b.Endpoint = strings.TrimRight(b.Endpoint, "/")
	}
	b.ID = "local"
	if b.Type != "local" {
		// Reuse the id when only secrets/fields of the current backend are
		// edited in place; otherwise keep old configs so old files stay
		// readable after switching backends for new files.
		sameTarget := current.Type == b.Type &&
			((b.Type == "ftp" && current.Host == b.Host && current.Username == b.Username && current.Directory == b.Directory) ||
				(b.Type == "s3" && current.Endpoint == b.Endpoint && current.Bucket == b.Bucket && current.Prefix == b.Prefix))
		if sameTarget && current.ID != "local" {
			b.ID = current.ID
		} else {
			b.ID = b.Type + "-" + randomToken(9)
		}
	}
	// Prove the backend really works before saving it.
	if e := a.testStorage(b); e != nil {
		fail(400, "storage connection failed: "+e.Error())
	}
	found := false
	for i := range v.Configs {
		if v.Configs[i].ID == b.ID {
			v.Configs[i] = b
			found = true
		}
	}
	if !found {
		v.Configs = append(v.Configs, b)
	}
	v.Current = b.ID
	a.saveStorage(v)
	a.audit(u, "storage.update", 0)
	respond(w, 200, maskedStorage(b))
}

func (a *App) testStorage(c StorageConfig) error {
	if c.Type == "local" {
		f, e := os.CreateTemp(a.Config.Storage, ".storage-test-")
		if e != nil {
			return e
		}
		name := f.Name()
		_, e = f.WriteString("baam")
		_ = f.Close()
		_ = os.Remove(name)
		return e
	}
	key := ".baam-storage-test-" + randomToken(9)
	if e := a.storagePut(c, key, bytes.NewReader([]byte("baam")), 4); e != nil {
		return e
	}
	defer func() { _ = a.storageDelete(c, key) }()
	rc, e := a.storageGet(c, key)
	if e != nil {
		return e
	}
	data, e := io.ReadAll(io.LimitReader(rc, 16))
	_ = rc.Close()
	if e != nil || string(data) != "baam" {
		return errors.New("storage read-back mismatch")
	}
	return nil
}

func (a *App) storagePut(c StorageConfig, key string, src io.Reader, size int64) error {
	switch c.Type {
	case "ftp":
		return ftpPut(c, key, src)
	case "s3":
		return s3Request(c, http.MethodPut, key, src, size)
	}
	return errors.New("unsupported storage")
}

func (a *App) storageGet(c StorageConfig, key string) (io.ReadCloser, error) {
	switch c.Type {
	case "ftp":
		return ftpGet(c, key)
	case "s3":
		return s3Get(c, key)
	}
	return nil, errors.New("unsupported storage")
}

func (a *App) storageDelete(c StorageConfig, key string) error {
	switch c.Type {
	case "ftp":
		return ftpDelete(c, key)
	case "s3":
		return s3Request(c, http.MethodDelete, key, nil, 0)
	}
	return nil
}

// deleteStored removes a media file from whichever backend holds it.
func (a *App) deleteStored(m Media) {
	_ = os.Remove(filepath.Join(a.Config.Storage, m.Path))
	_ = os.Remove(filepath.Join(a.Config.Storage, "cache", m.Path))
	if m.StorageID == "" || m.StorageID == "local" {
		return
	}
	if c, ok := a.loadStorage().byID(m.StorageID); ok && c.Type != "local" {
		_ = a.storageDelete(c, m.Path)
	}
}

// --- FTP / FTPS (explicit TLS) ---

type ftpConn struct {
	conn net.Conn
	r    *bufio.Reader
	c    StorageConfig
}

func ftpDial(c StorageConfig) (*ftpConn, error) {
	addr := net.JoinHostPort(c.Host, strconv.Itoa(c.Port))
	conn, e := net.DialTimeout("tcp", addr, 20*time.Second)
	if e != nil {
		return nil, e
	}
	f := &ftpConn{conn: conn, r: bufio.NewReader(conn), c: c}
	_ = conn.SetDeadline(time.Now().Add(60 * time.Second))
	if _, e = f.read(); e != nil {
		_ = conn.Close()
		return nil, e
	}
	if c.UseTLS {
		if e = f.cmd("AUTH TLS", 234); e != nil {
			_ = conn.Close()
			return nil, e
		}
		tconn := tls.Client(conn, &tls.Config{ServerName: c.Host, MinVersion: tls.VersionTLS12})
		if e = tconn.Handshake(); e != nil {
			_ = conn.Close()
			return nil, e
		}
		f.conn = tconn
		f.r = bufio.NewReader(tconn)
		if e = f.cmd("PBSZ 0", 200); e != nil {
			_ = tconn.Close()
			return nil, e
		}
		if e = f.cmd("PROT P", 200); e != nil {
			_ = tconn.Close()
			return nil, e
		}
	}
	if e = f.cmd("USER "+c.Username, 230, 331); e != nil {
		f.close()
		return nil, e
	}
	// If USER already logged in (230) PASS is still accepted by most servers;
	// only send it when needed is unknowable here, so try and ignore 503.
	_ = f.cmd("PASS "+c.Password, 230, 503)
	if e = f.cmd("TYPE I", 200); e != nil {
		f.close()
		return nil, e
	}
	if dir := strings.Trim(c.Directory, "/"); dir != "" {
		parts := strings.Split(dir, "/")
		cur := ""
		for _, p := range parts {
			if p == "" || p == "." || p == ".." {
				continue
			}
			cur = path.Join(cur, p)
			_ = f.cmd("MKD "+cur, 257, 550)
		}
		if e = f.cmd("CWD "+dir, 250); e != nil {
			f.close()
			return nil, e
		}
	}
	return f, nil
}

func (f *ftpConn) close() {
	_ = f.cmd("QUIT", 221)
	_ = f.conn.Close()
}

func (f *ftpConn) read() (int, error) {
	for {
		line, e := f.r.ReadString('\n')
		if e != nil {
			return 0, e
		}
		if len(line) >= 4 && line[3] == ' ' {
			code, _ := strconv.Atoi(line[:3])
			return code, nil
		}
		if len(line) < 4 {
			return 0, errors.New("bad ftp response")
		}
	}
}

func (f *ftpConn) cmd(cmd string, want ...int) error {
	if _, e := io.WriteString(f.conn, cmd+"\r\n"); e != nil {
		return e
	}
	code, e := f.read()
	if e != nil {
		return e
	}
	for _, w := range want {
		if code == w {
			return nil
		}
	}
	verb := strings.Fields(cmd)[0]
	return fmt.Errorf("ftp %s failed (%d)", verb, code)
}

func (f *ftpConn) dataConn() (net.Conn, error) {
	if _, e := io.WriteString(f.conn, "PASV\r\n"); e != nil {
		return nil, e
	}
	// Read the 227 line directly to parse the address.
	for {
		line, e := f.r.ReadString('\n')
		if e != nil {
			return nil, e
		}
		if strings.HasPrefix(line, "227") {
			start, end := strings.Index(line, "("), strings.Index(line, ")")
			if start < 0 || end < 0 {
				return nil, errors.New("bad PASV response")
			}
			nums := strings.Split(line[start+1:end], ",")
			if len(nums) != 6 {
				return nil, errors.New("bad PASV response")
			}
			vals := make([]int, 6)
			for i, n := range nums {
				vals[i], _ = strconv.Atoi(strings.TrimSpace(n))
			}
			host := fmt.Sprintf("%d.%d.%d.%d", vals[0], vals[1], vals[2], vals[3])
			// Many NAT'd servers advertise a private address; fall back to
			// the control host when the advertised one is not routable here.
			if ip := net.ParseIP(host); ip != nil && (ip.IsPrivate() || ip.IsLoopback()) {
				if hip := net.ParseIP(f.c.Host); hip == nil || !hip.IsPrivate() {
					host = f.c.Host
				}
			}
			port := vals[4]*256 + vals[5]
			conn, e := net.DialTimeout("tcp", net.JoinHostPort(host, strconv.Itoa(port)), 20*time.Second)
			if e != nil {
				return nil, e
			}
			_ = conn.SetDeadline(time.Now().Add(10 * time.Minute))
			if f.c.UseTLS {
				tconn := tls.Client(conn, &tls.Config{ServerName: f.c.Host, MinVersion: tls.VersionTLS12, InsecureSkipVerify: true})
				if e = tconn.Handshake(); e != nil {
					_ = conn.Close()
					return nil, e
				}
				return tconn, nil
			}
			return conn, nil
		}
		if len(line) >= 4 && line[3] == ' ' {
			return nil, errors.New("PASV refused")
		}
	}
}

func ftpPut(c StorageConfig, key string, src io.Reader) error {
	f, e := ftpDial(c)
	if e != nil {
		return e
	}
	defer f.close()
	data, e := f.dataConn()
	if e != nil {
		return e
	}
	if e = f.cmd("STOR "+path.Base(key), 150, 125); e != nil {
		_ = data.Close()
		return e
	}
	_, e = io.Copy(data, src)
	_ = data.Close()
	if e != nil {
		return e
	}
	code, e := f.read()
	if e != nil {
		return e
	}
	if code != 226 && code != 250 {
		return fmt.Errorf("ftp STOR failed (%d)", code)
	}
	return nil
}

type ftpReader struct {
	io.Reader
	data net.Conn
	f    *ftpConn
}

func (r *ftpReader) Close() error {
	_ = r.data.Close()
	_, _ = r.f.read()
	r.f.close()
	return nil
}

func ftpGet(c StorageConfig, key string) (io.ReadCloser, error) {
	f, e := ftpDial(c)
	if e != nil {
		return nil, e
	}
	data, e := f.dataConn()
	if e != nil {
		f.close()
		return nil, e
	}
	if e = f.cmd("RETR "+path.Base(key), 150, 125); e != nil {
		_ = data.Close()
		f.close()
		return nil, e
	}
	return &ftpReader{Reader: data, data: data, f: f}, nil
}

func ftpDelete(c StorageConfig, key string) error {
	f, e := ftpDial(c)
	if e != nil {
		return e
	}
	defer f.close()
	return f.cmd("DELE "+path.Base(key), 250, 550)
}

// --- S3 (SigV4, AWS and S3-compatible) ---

func s3URL(c StorageConfig, key string) string {
	full := strings.Trim(path.Join(strings.Trim(c.Prefix, "/"), key), "/")
	ep, _ := url.Parse(c.Endpoint)
	if c.PathStyle {
		ep.Path = path.Join(ep.Path, c.Bucket, full)
	} else {
		ep.Host = c.Bucket + "." + ep.Host
		ep.Path = path.Join(ep.Path, full)
	}
	return ep.String()
}

func s3Sign(c StorageConfig, req *http.Request, payloadHash string) {
	now := time.Now().UTC()
	amzDate := now.Format("20060102T150405Z")
	date := now.Format("20060102")
	req.Header.Set("X-Amz-Date", amzDate)
	req.Header.Set("X-Amz-Content-Sha256", payloadHash)
	headers := []string{"host", "x-amz-content-sha256", "x-amz-date"}
	sort.Strings(headers)
	var canon strings.Builder
	canon.WriteString(req.Method + "\n" + req.URL.EscapedPath() + "\n" + req.URL.RawQuery + "\n")
	for _, h := range headers {
		v := req.Host
		if h != "host" {
			v = req.Header.Get(h)
		}
		canon.WriteString(h + ":" + strings.TrimSpace(v) + "\n")
	}
	canon.WriteString("\n" + strings.Join(headers, ";") + "\n" + payloadHash)
	scope := date + "/" + c.Region + "/s3/aws4_request"
	sum := sha256.Sum256([]byte(canon.String()))
	toSign := "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n" + hex.EncodeToString(sum[:])
	hmacSHA := func(key []byte, data string) []byte {
		h := hmac.New(sha256.New, key)
		h.Write([]byte(data))
		return h.Sum(nil)
	}
	k := hmacSHA([]byte("AWS4"+c.SecretKey), date)
	k = hmacSHA(k, c.Region)
	k = hmacSHA(k, "s3")
	k = hmacSHA(k, "aws4_request")
	sig := hex.EncodeToString(hmacSHA(k, toSign))
	req.Header.Set("Authorization", "AWS4-HMAC-SHA256 Credential="+c.AccessKey+"/"+scope+", SignedHeaders="+strings.Join(headers, ";")+", Signature="+sig)
}

func s3Do(c StorageConfig, method, key string, body io.Reader, size int64) (*http.Response, error) {
	var buf []byte
	var e error
	if body != nil {
		buf, e = io.ReadAll(body)
		if e != nil {
			return nil, e
		}
	}
	sum := sha256.Sum256(buf)
	req, e := http.NewRequest(method, s3URL(c, key), bytes.NewReader(buf))
	if e != nil {
		return nil, e
	}
	if body != nil {
		req.ContentLength = int64(len(buf))
	}
	s3Sign(c, req, hex.EncodeToString(sum[:]))
	client := &http.Client{Timeout: 10 * time.Minute}
	resp, e := client.Do(req)
	if e != nil {
		return nil, e
	}
	if resp.StatusCode >= 300 {
		data, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
		_ = resp.Body.Close()
		return nil, fmt.Errorf("s3 %s failed (%d): %s", method, resp.StatusCode, strings.TrimSpace(string(data)))
	}
	return resp, nil
}

func s3Request(c StorageConfig, method, key string, body io.Reader, size int64) error {
	resp, e := s3Do(c, method, key, body, size)
	if e != nil {
		return e
	}
	_ = resp.Body.Close()
	return nil
}

func s3Get(c StorageConfig, key string) (io.ReadCloser, error) {
	resp, e := s3Do(c, http.MethodGet, key, nil, 0)
	if e != nil {
		return nil, e
	}
	return resp.Body, nil
}

var _ = gorm.ErrRecordNotFound
