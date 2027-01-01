package app

import (
	"bufio"
	"bytes"
	"crypto/rand"
	"encoding/binary"
	"errors"
	"fmt"
	"image"
	_ "image/gif"
	"image/jpeg"
	_ "image/png"
	"io"
	"mime"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"golang.org/x/image/draw"
	_ "golang.org/x/image/webp"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

const chunkSize = 64 * 1024
const headerSize = 44

func (a *App) writeEncrypted(f *os.File, src io.Reader, fid uint64, max int64) (int64, error) {
	if _, e := f.Write(make([]byte, headerSize)); e != nil {
		return 0, e
	}
	buf := make([]byte, chunkSize)
	var total int64
	var index uint64
	for {
		n, e := io.ReadFull(src, buf)
		if e != nil && e != io.EOF && e != io.ErrUnexpectedEOF {
			return total, e
		}
		if n == 0 {
			break
		}
		total += int64(n)
		if total > max {
			return total, APIError{413, "file exceeds configured limit"}
		}
		nonce := make([]byte, a.cipher.NonceSize())
		if _, e = rand.Read(nonce); e != nil {
			return total, e
		}
		aad := []byte(fmt.Sprintf("baam:file:%d:%d", fid, index))
		sealed := a.cipher.Seal(nonce, nonce, buf[:n], aad)
		if _, e = f.Write(sealed); e != nil {
			return total, e
		}
		index++
		if n < chunkSize {
			break
		}
	}
	if total == 0 {
		return 0, APIError{400, "empty file"}
	}
	header := make([]byte, headerSize)
	copy(header, "BAAM0001")
	binary.BigEndian.PutUint64(header[8:16], uint64(total))
	if _, e := rand.Read(header[16:28]); e != nil {
		return total, e
	}
	tag := a.cipher.Seal(nil, header[16:28], nil, []byte(fmt.Sprintf("baam:header:%d:%d", fid, total)))
	copy(header[28:], tag)
	if _, e := f.WriteAt(header, 0); e != nil {
		return total, e
	}
	return total, f.Sync()
}

type encryptedReader struct {
	a         *App
	f         *os.File
	fid       uint64
	size, pos int64
	cached    int64
	plain     []byte
}

func (a *App) openEncrypted(m Media) (*encryptedReader, error) {
	localPath := filepath.Join(a.Config.Storage, m.Path)
	if m.StorageID != "" && m.StorageID != "local" {
		cacheDir := filepath.Join(a.Config.Storage, "cache")
		_ = os.MkdirAll(cacheDir, 0700)
		localPath = filepath.Join(cacheDir, m.Path)
		if _, e := os.Stat(localPath); e != nil {
			c, ok := a.loadStorage().byID(m.StorageID)
			if !ok {
				return nil, errors.New("storage backend unavailable")
			}
			rc, e := a.storageGet(c, m.Path)
			if e != nil {
				return nil, e
			}
			tmp, e := os.CreateTemp(cacheDir, ".fetch-")
			if e != nil {
				_ = rc.Close()
				return nil, e
			}
			_, e = io.Copy(tmp, rc)
			_ = rc.Close()
			_ = tmp.Close()
			if e != nil {
				_ = os.Remove(tmp.Name())
				return nil, e
			}
			if e = os.Rename(tmp.Name(), localPath); e != nil {
				_ = os.Remove(tmp.Name())
				if _, e2 := os.Stat(localPath); e2 != nil {
					return nil, e
				}
			}
		}
	}
	f, e := os.Open(localPath)
	if e != nil {
		return nil, e
	}
	bad := func(e error) (*encryptedReader, error) { _ = f.Close(); return nil, e }
	h := make([]byte, headerSize)
	if _, e = io.ReadFull(f, h); e != nil {
		return bad(e)
	}
	if string(h[:8]) != "BAAM0001" || int64(binary.BigEndian.Uint64(h[8:16])) != m.Size {
		return bad(errors.New("invalid media header"))
	}
	if _, e = a.cipher.Open(nil, h[16:28], h[28:], []byte(fmt.Sprintf("baam:header:%d:%d", m.ID, m.Size))); e != nil {
		return bad(e)
	}
	return &encryptedReader{a: a, f: f, fid: m.ID, size: m.Size, cached: -1}, nil
}
func (e *encryptedReader) Seek(offset int64, whence int) (int64, error) {
	switch whence {
	case io.SeekStart:
	case io.SeekCurrent:
		offset += e.pos
	case io.SeekEnd:
		offset += e.size
	default:
		return e.pos, errors.New("invalid seek")
	}
	if offset < 0 {
		return e.pos, errors.New("negative seek")
	}
	e.pos = offset
	return e.pos, nil
}
func (e *encryptedReader) Read(p []byte) (int, error) {
	if e.pos >= e.size {
		return 0, io.EOF
	}
	done := 0
	for len(p) > 0 && e.pos < e.size {
		index := e.pos / chunkSize
		if index != e.cached {
			n := int64(chunkSize)
			if left := e.size - index*chunkSize; left < n {
				n = left
			}
			frame := make([]byte, n+28)
			if _, err := e.f.ReadAt(frame, headerSize+index*(chunkSize+28)); err != nil {
				return done, err
			}
			plain, err := e.a.cipher.Open(nil, frame[:12], frame[12:], []byte(fmt.Sprintf("baam:file:%d:%d", e.fid, index)))
			if err != nil {
				return done, err
			}
			e.plain = plain
			e.cached = index
		}
		n := copy(p, e.plain[e.pos%chunkSize:])
		p = p[n:]
		e.pos += int64(n)
		done += n
	}
	return done, nil
}
func (e *encryptedReader) Close() error { return e.f.Close() }

// compressImageData caps the long edge and re-encodes at high quality so
// story/attachment photos shrink a lot with no visible quality loss. It
// returns the original bytes whenever re-encoding would not help, and for
// formats that must stay untouched (animated GIF, alpha PNG).
func compressImageData(data []byte, format string, maxDim int) ([]byte, string) {
	if format == "gif" {
		return data, ""
	}
	im, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return data, ""
	}
	b := im.Bounds()
	width, height := b.Dx(), b.Dy()
	if width <= 0 || height <= 0 {
		return data, ""
	}
	if hasAlpha(im) {
		return data, ""
	}
	if width > maxDim || height > maxDim {
		if width >= height {
			height = height * maxDim / width
			width = maxDim
		} else {
			width = width * maxDim / height
			height = maxDim
		}
		if width < 1 {
			width = 1
		}
		if height < 1 {
			height = 1
		}
		dst := image.NewRGBA(image.Rect(0, 0, width, height))
		draw.CatmullRom.Scale(dst, dst.Bounds(), im, b, draw.Over, nil)
		im = dst
	}
	var out bytes.Buffer
	if err := jpeg.Encode(&out, im, &jpeg.Options{Quality: 88}); err != nil {
		return data, ""
	}
	if out.Len() >= len(data) {
		return data, ""
	}
	return out.Bytes(), "image/jpeg"
}

func hasAlpha(im image.Image) bool {
	if o, ok := im.(interface{ Opaque() bool }); ok {
		return !o.Opaque()
	}
	return false
}

func (a *App) upload(w http.ResponseWriter, r *http.Request, u User) {
	_ = http.NewResponseController(w).SetReadDeadline(time.Now().Add(5 * time.Minute))
	select {
	case a.uploads <- struct{}{}:
		defer func() { <-a.uploads }()
	default:
		fail(429, "upload queue busy")
	}
	kind, purpose := r.URL.Query().Get("kind"), r.URL.Query().Get("purpose")
	uploadID := r.URL.Query().Get("upload_id")
	if uploadID != "" && a.uploadCancelled(u.ID, uploadID) {
		fail(499, "upload cancelled")
	}
	if purpose == "" {
		purpose = "attachment"
	}
	if !contains([]string{"attachment", "avatar", "story"}, purpose) {
		fail(400, "invalid media purpose")
	}
	if purpose == "avatar" {
		kind = "avatar"
	} else {
		if !contains([]string{"image", "video", "voice", "music", "document"}, kind) {
			fail(400, "invalid media kind")
		}
		a.require(u, "chat."+kind)
	}
	if purpose == "story" {
		a.require(u, "story.create")
		if kind != "image" && kind != "video" {
			fail(400, "stories require image or video")
		}
	}
	max := a.limitsFor(u).Upload[kind]
	if max <= 0 {
		fail(403, "uploads disabled for this type")
	}
	if max > 512<<20 {
		max = 512 << 20
	}
	r.Body = http.MaxBytesReader(w, r.Body, max+(1<<20))
	parts, err := r.MultipartReader()
	if err != nil {
		fail(400, "multipart upload required")
	}
	p, err := parts.NextPart()
	if err != nil || p.FormName() != "file" {
		fail(400, "first multipart field must be file")
	}
	defer p.Close()
	reader := bufio.NewReader(p)
	prefix, _ := reader.Peek(512)
	detected := http.DetectContentType(prefix)
	if (kind == "voice" || kind == "music") && len(prefix) >= 4 && string(prefix[:4]) == "fLaC" {
		detected = "audio/flac"
	}
	if (kind == "voice" || kind == "music") && len(prefix) >= 12 && string(prefix[4:8]) == "ftyp" && (string(prefix[8:12]) == "M4A " || string(prefix[8:12]) == "M4B ") {
		detected = "audio/mp4"
	}
	if (kind == "voice" || kind == "music") && len(prefix) > 1 && prefix[0] == 0xff && (prefix[1]&0xf6) == 0xf0 {
		detected = "audio/aac"
	}
	name := filepath.Base(strings.ReplaceAll(p.FileName(), "\\", "/"))
	if len([]rune(name)) > 180 {
		name = string([]rune(name)[:180])
	}
	if !validName(name, 190) {
		name = "file"
	}
	var source io.Reader = reader
	if kind == "avatar" || kind == "image" {
		data, err := io.ReadAll(io.LimitReader(reader, max+1))
		check(err)
		if int64(len(data)) > max {
			fail(413, "image too large")
		}
		cfg, format, err := image.DecodeConfig(bytes.NewReader(data))
		if err != nil || cfg.Width <= 0 || cfg.Height <= 0 || int64(cfg.Width)*int64(cfg.Height) > 40_000_000 {
			fail(400, "invalid image or too many pixels")
		}
		if kind == "avatar" {
			im, _, e := image.Decode(bytes.NewReader(data))
			if e != nil {
				fail(400, "cannot decode avatar")
			}
			width, height := cfg.Width, cfg.Height
			if width > 1024 || height > 1024 {
				if width >= height {
					height = height * 1024 / width
					width = 1024
				} else {
					width = width * 1024 / height
					height = 1024
				}
				if width < 1 {
					width = 1
				}
				if height < 1 {
					height = 1
				}
				dst := image.NewRGBA(image.Rect(0, 0, width, height))
				draw.CatmullRom.Scale(dst, dst.Bounds(), im, im.Bounds(), draw.Over, nil)
				im = dst
			}
			var out bytes.Buffer
			check(jpeg.Encode(&out, im, &jpeg.Options{Quality: 84}))
			data = out.Bytes()
			detected = "image/jpeg"
			name = "avatar.jpg"
		}
		if kind == "image" {
			maxDim := 2560
			if purpose == "story" {
				maxDim = 1920
			}
			if compressed, mimeType := compressImageData(data, format, maxDim); mimeType != "" {
				data = compressed
				detected = mimeType
				name = strings.TrimSuffix(name, filepath.Ext(name)) + ".jpg"
			}
		}
		source = bytes.NewReader(data)
	}
	if kind == "video" && !strings.HasPrefix(detected, "video/") {
		fail(400, "unsupported video container; use document for arbitrary files")
	}
	if (kind == "voice" || kind == "music") && !strings.HasPrefix(detected, "audio/") && detected != "application/ogg" && detected != "video/webm" {
		fail(400, "unsupported audio container")
	}
	backend := a.currentStorage()
	m := Media{OwnerID: u.ID, Kind: kind, Purpose: purpose, Name: name, MIME: detected, Path: randomToken(24) + ".bin", UploadID: uploadID, StorageID: backend.ID}
	check(a.DB.Create(&m).Error)
	path := filepath.Join(a.Config.Storage, m.Path)
	f, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_RDWR, 0600)
	if err != nil {
		_ = a.DB.Delete(&m).Error
		check(err)
	}
	ok := false
	defer func() {
		_ = f.Close()
		if !ok {
			_ = os.Remove(path)
			if backend.Type != "local" {
				_ = a.storageDelete(backend, m.Path)
			}
			_ = a.DB.Delete(&m).Error
		}
	}()
	size, err := a.writeEncrypted(f, source, m.ID, max)
	check(err)
	if backend.Type != "local" {
		if _, e := f.Seek(0, io.SeekStart); e != nil {
			check(e)
		}
		info, e := f.Stat()
		check(e)
		if e := a.storagePut(backend, m.Path, f, info.Size()); e != nil {
			fail(502, "storage upload failed")
		}
		_ = f.Close()
		_ = os.Remove(path)
	}
	if uploadID != "" && a.uploadCancelled(u.ID, uploadID) {
		// Cancelled mid/just-after upload: deferred cleanup removes the
		// partial/complete file and its record; nothing is saved.
		fail(499, "upload cancelled")
	}
	m.Size = size
	check(a.DB.Save(&m).Error)
	ok = true
	respond(w, 201, m)
}
func (a *App) canSeeMedia(u User, m Media) bool {
	if m.OwnerID == u.ID {
		return true
	}
	// Moderators reviewing a report can open the reported message media.
	if a.allowed(u, "admin.reports") {
		var n int64
		check(a.DB.Model(&Report{}).Where("target_type = ? AND target_id IN (?)", "message", a.DB.Model(&Attachment{}).Select("message_id").Where("media_id = ?", m.ID)).Count(&n).Error)
		if n > 0 {
			return true
		}
	}
	var n int64
	if m.Purpose == "avatar" {
		check(a.DB.Model(&User{}).Where("avatar_id = ?", m.ID).Count(&n).Error)
		if n > 0 {
			return true
		}
		check(a.DB.Model(&Conversation{}).Where("avatar_id = ? AND id NOT IN (?) AND (visibility = ? OR id IN (?))", m.ID, bannedConversationIDs(a.DB, u.ID), "public", a.DB.Model(&Member{}).Select("conversation_id").Where("user_id = ?", u.ID)).Count(&n).Error)
		return n > 0
	}
	if m.Purpose == "story" {
		var stories []Story
		check(a.DB.Where("media_id = ? AND expires_at > ?", m.ID, time.Now()).Find(&stories).Error)
		for _, s := range stories {
			if a.canSeeStory(u, s) {
				return true
			}
		}
		return false
	}
	check(a.DB.Model(&Attachment{}).Where("media_id = ? AND message_id IN (?)", m.ID, a.DB.Model(&Message{}).Select("id").Where("deleted = ? AND conversation_id IN (?) AND id NOT IN (?)", false, a.DB.Model(&Member{}).Select("conversation_id").Where("user_id = ? AND conversation_id NOT IN (?)", u.ID, bannedConversationIDs(a.DB, u.ID)), a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID))).Count(&n).Error)
	return n > 0
}
func (a *App) download(w http.ResponseWriter, r *http.Request, u User) {
	var m Media
	if a.DB.First(&m, id(r)).Error != nil || !a.canSeeMedia(u, m) {
		fail(404, "media not found")
	}
	if m.Removed {
		fail(410, "file expired")
	}
	etag := fmt.Sprintf("\"baam-media-%d-%d-%d\"", m.ID, m.Size, m.CreatedAt.Unix())
	w.Header().Set("ETag", etag)
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	if match := r.Header.Get("If-None-Match"); match == etag || match == "*" {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	reader, err := a.openEncrypted(m)
	if err != nil {
		fail(410, "file unavailable")
	}
	defer reader.Close()
	w.Header().Set("Content-Type", m.MIME)
	disposition := "attachment"
	if r.URL.Query().Get("inline") == "1" && (strings.HasPrefix(m.MIME, "image/") || strings.HasPrefix(m.MIME, "video/") || strings.HasPrefix(m.MIME, "audio/")) {
		disposition = "inline"
	}
	w.Header().Set("Content-Disposition", mime.FormatMediaType(disposition, map[string]string{"filename": m.Name}))
	http.ServeContent(w, r, m.Name, m.CreatedAt, reader)
}
func (a *App) avatarID(u User, fid uint64) *uint64 {
	if fid == 0 {
		return nil
	}
	var m Media
	if a.DB.Where("id = ? AND owner_id = ? AND purpose = ? AND removed = ?", fid, u.ID, "avatar", false).First(&m).Error != nil {
		fail(400, "invalid avatar")
	}
	return &fid
}
func (a *App) setAvatar(w http.ResponseWriter, r *http.Request, u User) {
	var avatar *uint64
	if r.Method == "PUT" {
		var b struct {
			MediaID uint64 `json:"media_id"`
		}
		decode(r, &b)
		avatar = a.avatarID(u, b.MediaID)
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if avatar != nil {
			var f Media
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ? AND owner_id = ? AND purpose = ? AND removed = ?", *avatar, u.ID, "avatar", false).First(&f).Error; e != nil {
				return APIError{400, "avatar unavailable"}
			}
		}
		return tx.Model(&u).Update("avatar_id", avatar).Error
	}))
	check(a.DB.First(&u, u.ID).Error)
	respond(w, 200, u)
}

// deleteMedia removes an uploaded-but-unsent file immediately (the client
// calls it when the user cancels an attachment after upload finished).
// Referenced media (message/avatar/story) can never be deleted this way;
// anything still orphaned is also swept after 24h by sweep().
func (a *App) deleteMedia(w http.ResponseWriter, r *http.Request, u User) {
	var m Media
	if a.DB.Where("id = ? AND owner_id = ?", id(r), u.ID).First(&m).Error != nil {
		fail(404, "media not found")
	}
	if mediaReferenced(a.DB, m.ID) || m.Retained {
		fail(409, "media is in use")
	}
	check(a.DB.Delete(&Media{}, m.ID).Error)
	a.deleteStored(m)
	respond(w, 200, map[string]bool{"ok": true})
}
func mediaReferenced(tx *gorm.DB, mid uint64) bool {
	var n int64
	for _, model := range []any{&User{}, &Conversation{}} {
		check(tx.Model(model).Where("avatar_id = ?", mid).Count(&n).Error)
		if n > 0 {
			return true
		}
	}
	check(tx.Model(&Attachment{}).Where("media_id = ?", mid).Count(&n).Error)
	if n > 0 {
		return true
	}
	check(tx.Model(&Story{}).Where("media_id = ? AND expires_at > ?", mid, time.Now()).Count(&n).Error)
	return n > 0
}

func (a *App) uploadCancelled(uid uint64, uploadID string) bool {
	a.uploadMu.Lock()
	defer a.uploadMu.Unlock()
	_, ok := a.cancelled[fmt.Sprintf("%d:%s", uid, uploadID)]
	return ok
}

// cancelUpload registers the cancellation so an in-flight upload with this
// client id is discarded, and deletes the file if it already completed
// (but is not referenced by any message/story/avatar yet).
func (a *App) cancelUpload(w http.ResponseWriter, r *http.Request, u User) {
	uploadID := r.PathValue("upload")
	if len(uploadID) < 8 || len(uploadID) > 64 {
		fail(400, "invalid upload id")
	}
	a.uploadMu.Lock()
	if a.cancelled == nil {
		a.cancelled = map[string]time.Time{}
	}
	for k, t := range a.cancelled {
		if time.Since(t) > time.Hour {
			delete(a.cancelled, k)
		}
	}
	a.cancelled[fmt.Sprintf("%d:%s", u.ID, uploadID)] = time.Now()
	a.uploadMu.Unlock()
	var ms []Media
	check(a.DB.Where("owner_id = ? AND upload_id = ?", u.ID, uploadID).Find(&ms).Error)
	for _, m := range ms {
		if mediaReferenced(a.DB, m.ID) || m.Retained {
			continue
		}
		check(a.DB.Delete(&Media{}, m.ID).Error)
		a.deleteStored(m)
	}
	respond(w, 200, map[string]bool{"ok": true})
}
