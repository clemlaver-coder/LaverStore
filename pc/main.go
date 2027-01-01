// Laver Store (PC) : liste les applications publiées sur GitHub (clemlaver-coder)
// et les installe en un clic. Un seul exécutable : serveur local + interface web.
package main

import (
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"
)

//go:embed ui/index.html
var uiFS embed.FS

const (
	githubUser = "clemlaver-coder"
	userAgent  = "LaverStore/1.0"
	apiBase    = "https://api.github.com"
	appVersion = "1.1.0"
)

var errNotFound = errors.New("not found")

type ghRepo struct {
	Name          string `json:"name"`
	Description   string `json:"description"`
	Fork          bool   `json:"fork"`
	DefaultBranch string `json:"default_branch"`
}

type ghAsset struct {
	Name               string `json:"name"`
	Size               int64  `json:"size"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

type ghRelease struct {
	TagName string    `json:"tag_name"`
	Name    string    `json:"name"`
	Body    string    `json:"body"`
	Assets  []ghAsset `json:"assets"`
}

type Asset struct {
	Name     string `json:"name"`
	URL      string `json:"url"`
	Size     int64  `json:"size"`
	Platform string `json:"platform"` // windows | android
	Kind     string `json:"kind"`     // installer | portable | apk
}

type App struct {
	Repo        string   `json:"repo"`
	Name        string   `json:"name"`
	Description string   `json:"description"`
	Version     string   `json:"version"`
	URL         string   `json:"url"`
	Assets      []Asset  `json:"assets"`
	Readme      string   `json:"readme"`
	Screenshots []string `json:"screenshots"`
	Installed   string   `json:"installed"`
}

// ---------- GitHub ----------

func httpGetJSON(url string, v any) error {
	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", userAgent)
	req.Header.Set("Accept", "application/vnd.github+json")
	client := &http.Client{Timeout: 20 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	switch {
	case resp.StatusCode == 404:
		return errNotFound
	case resp.StatusCode == 403 || resp.StatusCode == 429:
		return errors.New("limite de l'API GitHub atteinte, réessayez dans quelques minutes")
	case resp.StatusCode != 200:
		return fmt.Errorf("GitHub a répondu HTTP %d", resp.StatusCode)
	}
	return json.NewDecoder(resp.Body).Decode(v)
}

// ---------- README et captures d'écran ----------

var (
	mdImageRe   = regexp.MustCompile(`!\[[^\]]*\]\(\s*<?([^)\s>]+)>?(?:\s+"[^"]*")?\s*\)`)
	htmlImageRe = regexp.MustCompile(`(?i)<img[^>]+src\s*=\s*["']([^"']+)["']`)
)

func httpGetText(url string) (string, error) {
	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", userAgent)
	client := &http.Client{Timeout: 20 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return "", fmt.Errorf("GitHub a répondu HTTP %d", resp.StatusCode)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, 300<<10))
	if err != nil {
		return "", err
	}
	return string(data), nil
}

// fetchReadme lit le README du dépôt via raw.githubusercontent.com
// (aucune limite de l'API GitHub) et renvoie le texte et l'URL brute du dossier.
func fetchReadme(repo, branch string) (string, string) {
	if branch == "" {
		branch = "main"
	}
	for _, b := range []string{branch, "master"} {
		url := fmt.Sprintf("https://raw.githubusercontent.com/%s/%s/%s/README.md", githubUser, repo, b)
		text, err := httpGetText(url)
		if err == nil && strings.TrimSpace(text) != "" {
			base := url[:strings.LastIndex(url, "/")+1]
			return strings.TrimSpace(text) + "\n", base
		}
	}
	return "", ""
}

func isImageURL(u string) bool {
	lower := strings.ToLower(u)
	if i := strings.IndexAny(lower, "?#"); i >= 0 {
		lower = lower[:i]
	}
	for _, ext := range []string{".png", ".jpg", ".jpeg", ".webp", ".gif"} {
		if strings.HasSuffix(lower, ext) {
			return true
		}
	}
	return false
}

func resolveImageURL(base, ref string) string {
	ref = strings.TrimSpace(ref)
	if ref == "" {
		return ""
	}
	if strings.HasPrefix(ref, "http://") || strings.HasPrefix(ref, "https://") {
		return ref
	}
	if strings.HasPrefix(ref, "//") {
		return "https:" + ref
	}
	if strings.HasPrefix(ref, "/") {
		return "https://raw.githubusercontent.com" + ref
	}
	ref = strings.TrimPrefix(ref, "./")
	if strings.Contains(ref, "../") {
		return ""
	}
	return base + ref
}

// extractScreenshots trouve les images du README. base est l'URL brute du
// dossier du README (elle finit par "/").
func extractScreenshots(readme, base string) []string {
	seen := map[string]bool{}
	var out []string
	add := func(raw string) {
		if len(out) >= 8 {
			return
		}
		u := resolveImageURL(base, raw)
		if u == "" || !strings.HasPrefix(u, "https://") || !isImageURL(u) {
			return
		}
		lower := strings.ToLower(u)
		if strings.Contains(lower, "shields.io") || strings.Contains(lower, "badge") {
			return
		}
		if seen[u] {
			return
		}
		seen[u] = true
		out = append(out, u)
	}
	for _, m := range mdImageRe.FindAllStringSubmatch(readme, -1) {
		add(m[1])
	}
	for _, m := range htmlImageRe.FindAllStringSubmatch(readme, -1) {
		add(m[1])
	}
	return out
}

func rankAsset(a Asset) int {
	switch {
	case a.Platform == "windows" && a.Kind == "installer":
		return 0
	case a.Platform == "windows":
		return 1
	default:
		return 2
	}
}

func cleanVersion(tag string) string {
	tag = strings.TrimSpace(tag)
	for i := 0; i < len(tag); i++ {
		if tag[i] >= '0' && tag[i] <= '9' {
			return tag[i:]
		}
	}
	return strings.TrimPrefix(tag, "v")
}

func prettyName(repo string) string {
	parts := strings.FieldsFunc(repo, func(r rune) bool { return r == '-' || r == '_' || r == '.' })
	for i, p := range parts {
		if p == "" {
			continue
		}
		lower := strings.ToLower(p)
		parts[i] = strings.ToUpper(lower[:1]) + lower[1:]
	}
	return strings.Join(parts, " ")
}

var (
	cacheMu   sync.Mutex
	cacheApps []App
	cacheTime time.Time
)

func fetchApps(force bool) ([]App, error) {
	cacheMu.Lock()
	if !force && cacheApps != nil && time.Since(cacheTime) < 5*time.Minute {
		apps := cacheApps
		cacheMu.Unlock()
		return apps, nil
	}
	cacheMu.Unlock()

	var repos []ghRepo
	if err := httpGetJSON(fmt.Sprintf("%s/users/%s/repos?per_page=100&sort=updated", apiBase, githubUser), &repos); err != nil {
		return nil, err
	}

	ch := make(chan *App, len(repos))
	sem := make(chan struct{}, 6)
	var wg sync.WaitGroup
	for _, r := range repos {
		// Laver Store ne s'affiche pas dans sa propre liste.
		if r.Fork || strings.EqualFold(r.Name, "LaverStore") {
			continue
		}
		wg.Add(1)
		go func(r ghRepo) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()

			var rel ghRelease
			err := httpGetJSON(fmt.Sprintf("%s/repos/%s/%s/releases/latest", apiBase, githubUser, r.Name), &rel)
			if err != nil {
				ch <- nil
				return
			}
			var assets []Asset
			var releaseShots []string
			for _, a := range rel.Assets {
				lower := strings.ToLower(a.Name)
				switch {
				case strings.HasSuffix(lower, ".apk"):
					assets = append(assets, Asset{Name: a.Name, URL: a.BrowserDownloadURL, Size: a.Size, Platform: "android", Kind: "apk"})
				case strings.HasSuffix(lower, ".exe"):
					kind := "portable"
					if strings.Contains(lower, "setup") || strings.Contains(lower, "install") {
						kind = "installer"
					}
					assets = append(assets, Asset{Name: a.Name, URL: a.BrowserDownloadURL, Size: a.Size, Platform: "windows", Kind: kind})
				case isImageURL(lower):
					if len(releaseShots) < 8 {
						releaseShots = append(releaseShots, a.BrowserDownloadURL)
					}
				}
			}
			if len(assets) == 0 {
				ch <- nil
				return
			}
			hasReleaseAPK := false
			for _, a := range assets {
				if a.Platform == "android" && !strings.Contains(strings.ToLower(a.Name), "debug") {
					hasReleaseAPK = true
				}
			}
			if hasReleaseAPK {
				filtered := assets[:0]
				for _, a := range assets {
					if a.Platform == "android" && strings.Contains(strings.ToLower(a.Name), "debug") {
						continue
					}
					filtered = append(filtered, a)
				}
				assets = filtered
			}
			sort.SliceStable(assets, func(i, j int) bool { return rankAsset(assets[i]) < rankAsset(assets[j]) })
			desc := strings.TrimSpace(r.Description)
			if desc == "" {
				desc = strings.TrimSpace(rel.Name)
			}

			readme, base := fetchReadme(r.Name, r.DefaultBranch)
			shots := []string{}
			if readme != "" {
				shots = extractScreenshots(readme, base)
			}
			for _, s := range releaseShots {
				if len(shots) >= 8 {
					break
				}
				shots = append(shots, s)
			}

			ch <- &App{
				Repo:        r.Name,
				Name:        prettyName(r.Name),
				Description: desc,
				Version:     cleanVersion(rel.TagName),
				URL:         "https://github.com/" + githubUser + "/" + r.Name,
				Assets:      assets,
				Readme:      readme,
				Screenshots: shots,
			}
		}(r)
	}
	wg.Wait()
	close(ch)

	var apps []App
	for a := range ch {
		if a != nil {
			apps = append(apps, *a)
		}
	}
	sort.Slice(apps, func(i, j int) bool {
		return strings.ToLower(apps[i].Name) < strings.ToLower(apps[j].Name)
	})

	cacheMu.Lock()
	cacheApps, cacheTime = apps, time.Now()
	cacheMu.Unlock()
	return apps, nil
}

// ---------- Mises à jour et applications installées ----------

// versionNumbers extrait les nombres d'un numéro de version (« v1.2.3 » → [1 2 3]).
func versionNumbers(v string) []int {
	var out []int
	cur, has := 0, false
	for i := 0; i < len(v); i++ {
		c := v[i]
		if c >= '0' && c <= '9' {
			cur = cur*10 + int(c-'0')
			has = true
		} else if has {
			out = append(out, cur)
			cur, has = 0, false
		}
	}
	if has {
		out = append(out, cur)
	}
	return out
}

// compareVersions renvoie -1, 0 ou 1 (« 1.6 » et « 1.6.0 » sont égaux).
func compareVersions(a, b string) int {
	x, y := versionNumbers(a), versionNumbers(b)
	n := len(x)
	if len(y) > n {
		n = len(y)
	}
	for i := 0; i < n; i++ {
		var va, vb int
		if i < len(x) {
			va = x[i]
		}
		if i < len(y) {
			vb = y[i]
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	return 0
}

type SelfInfo struct {
	Repo            string `json:"repo"`
	Version         string `json:"version"`
	Latest          string `json:"latest"`
	UpdateAvailable bool   `json:"updateAvailable"`
	ExeName         string `json:"exeName"`
	ExeURL          string `json:"exeUrl"`
}

var (
	selfMu    sync.Mutex
	selfCache SelfInfo
	selfTime  time.Time
)

// fetchSelfInfo regarde la dernière release de Laver Store pour savoir s'il faut se mettre à jour.
func fetchSelfInfo(force bool) SelfInfo {
	selfMu.Lock()
	if !force && selfCache.Version != "" && time.Since(selfTime) < 5*time.Minute {
		s := selfCache
		selfMu.Unlock()
		return s
	}
	selfMu.Unlock()

	info := SelfInfo{Repo: "LaverStore", Version: appVersion}
	var rel ghRelease
	if err := httpGetJSON(fmt.Sprintf("%s/repos/%s/LaverStore/releases/latest", apiBase, githubUser), &rel); err == nil {
		info.Latest = cleanVersion(rel.TagName)
		for _, a := range rel.Assets {
			lower := strings.ToLower(a.Name)
			if strings.HasSuffix(lower, ".exe") && strings.Contains(lower, "laverstore") {
				info.ExeName, info.ExeURL = a.Name, a.BrowserDownloadURL
				break
			}
		}
		info.UpdateAvailable = info.Latest != "" && compareVersions(appVersion, info.Latest) < 0
	}
	selfMu.Lock()
	selfCache, selfTime = info, time.Now()
	selfMu.Unlock()
	return info
}

var installedMu sync.Mutex

func installedPath() string {
	dir, err := os.UserConfigDir()
	if err != nil || dir == "" {
		dir = os.TempDir()
	}
	return filepath.Join(dir, "LaverStore", "installed.json")
}

func loadInstalled() map[string]string {
	out := map[string]string{}
	if data, err := os.ReadFile(installedPath()); err == nil {
		_ = json.Unmarshal(data, &out)
	}
	return out
}

// markInstalled retient la version d'une application installée par Laver Store.
func markInstalled(repo, version string) {
	if repo == "" || version == "" {
		return
	}
	installedMu.Lock()
	defer installedMu.Unlock()
	m := loadInstalled()
	m[repo] = version
	if err := os.MkdirAll(filepath.Dir(installedPath()), 0o755); err != nil {
		return
	}
	if data, err := json.MarshalIndent(m, "", "  "); err == nil {
		_ = os.WriteFile(installedPath(), data, 0o644)
	}
}

func downloadFile(url, dest string) error {
	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", userAgent)
	client := &http.Client{Timeout: 10 * time.Minute}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("GitHub a répondu HTTP %d", resp.StatusCode)
	}
	f, err := os.Create(dest)
	if err != nil {
		return err
	}
	if _, err := io.Copy(f, resp.Body); err != nil {
		f.Close()
		return err
	}
	return f.Close()
}

// startSelfUpdate télécharge la nouvelle version, remplace l'exécutable après
// la fermeture de Laver Store, puis relance l'application.
func startSelfUpdate(info SelfInfo) error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	if resolved, rerr := filepath.EvalSymlinks(exe); rerr == nil {
		exe = resolved
	}
	dir := filepath.Join(os.TempDir(), "LaverStore-update")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	newExe := filepath.Join(dir, filepath.Base(info.ExeName))
	if err := downloadFile(info.ExeURL, newExe); err != nil {
		return err
	}
	script := filepath.Join(dir, "update.cmd")
	body := "@echo off\r\n" +
		"setlocal\r\n" +
		"for /L %%i in (1,1,30) do (\r\n" +
		"  move /Y \"" + newExe + "\" \"" + exe + "\" >nul 2>&1 && goto done\r\n" +
		"  ping 127.0.0.1 -n 2 >nul\r\n" +
		")\r\n" +
		"goto end\r\n" +
		":done\r\n" +
		"start \"\" \"" + exe + "\"\r\n" +
		":end\r\n" +
		"del \"%~f0\" >nul 2>&1\r\n"
	if err := os.WriteFile(script, []byte(body), 0o644); err != nil {
		return err
	}
	if err := exec.Command("cmd", "/c", script).Start(); err != nil {
		return err
	}
	go func() {
		time.Sleep(500 * time.Millisecond)
		os.Exit(0)
	}()
	return nil
}

var (
	repoNameRe   = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,100}$`)
	versionTagRe = regexp.MustCompile(`^[0-9A-Za-z._-]{1,32}$`)
)

// ---------- Jobs d'installation ----------

type Job struct {
	ID       string `json:"id"`
	Repo     string `json:"repo"`
	Version  string `json:"version"`
	Name     string `json:"name"`
	State    string `json:"state"` // downloading | launching | done | error
	Received int64  `json:"received"`
	Total    int64  `json:"total"`
	Message  string `json:"message"`
}

var (
	jobsMu sync.Mutex
	jobs   = map[string]*Job{}
)

func updateJob(id string, fn func(j *Job)) {
	jobsMu.Lock()
	defer jobsMu.Unlock()
	if j, ok := jobs[id]; ok {
		fn(j)
	}
}

func getJob(id string) Job {
	jobsMu.Lock()
	defer jobsMu.Unlock()
	if j, ok := jobs[id]; ok {
		return *j
	}
	return Job{}
}

func startJob(url, name, platform, kind string, size int64, repo, version string) Job {
	job := Job{ID: fmt.Sprintf("%d", time.Now().UnixNano()), Repo: repo, Version: version, Name: name, State: "downloading", Total: size}
	jobsMu.Lock()
	jobs[job.ID] = &job
	jobsMu.Unlock()
	go runJob(job.ID, url, name, platform, kind, repo, version)
	return job
}

func runJob(id, url, name, platform, kind, repo, version string) {
	dir := filepath.Join(os.TempDir(), "LaverStore")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Dossier temporaire: " + err.Error() })
		return
	}
	dest := filepath.Join(dir, filepath.Base(name))

	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = err.Error() })
		return
	}
	req.Header.Set("User-Agent", userAgent)
	client := &http.Client{Timeout: 15 * time.Minute}
	resp, err := client.Do(req)
	if err != nil {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Téléchargement impossible: " + err.Error() })
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = fmt.Sprintf("GitHub a répondu HTTP %d", resp.StatusCode) })
		return
	}
	if resp.ContentLength > 0 {
		updateJob(id, func(j *Job) { j.Total = resp.ContentLength })
	}

	f, err := os.Create(dest)
	if err != nil {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Écriture impossible: " + err.Error() })
		return
	}
	buf := make([]byte, 64*1024)
	var received int64
	last := time.Now()
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				f.Close()
				updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Écriture impossible: " + werr.Error() })
				return
			}
			received += int64(n)
			if time.Since(last) > 200*time.Millisecond {
				last = time.Now()
				r := received
				updateJob(id, func(j *Job) { j.Received = r })
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			f.Close()
			updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Téléchargement interrompu: " + rerr.Error() })
			return
		}
	}
	f.Close()
	updateJob(id, func(j *Job) {
		j.Received = received
		j.State = "launching"
		j.Message = "Téléchargé. Installation…"
	})

	msg, ierr := installFile(dest, platform, kind, name)
	if ierr != nil {
		updateJob(id, func(j *Job) { j.State = "error"; j.Message = "Installation impossible: " + ierr.Error() })
		return
	}
	if platform == "windows" && repo != "" && version != "" {
		markInstalled(repo, version)
	}
	updateJob(id, func(j *Job) { j.State = "done"; j.Message = msg })
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		return err
	}
	return out.Close()
}

func installFile(path, platform, kind, origName string) (string, error) {
	if platform == "android" {
		home, err := os.UserHomeDir()
		if err != nil {
			return "", err
		}
		dl := filepath.Join(home, "Downloads")
		if st, serr := os.Stat(dl); serr != nil || !st.IsDir() {
			dl = home
		}
		dest := filepath.Join(dl, filepath.Base(origName))
		if err := copyFile(path, dest); err != nil {
			return "", err
		}
		if runtime.GOOS == "windows" {
			_ = exec.Command("explorer", "/select,"+dest).Start()
		}
		return "APK enregistré : " + dest + ". Copiez-le sur votre téléphone pour l'installer.", nil
	}

	// Application Windows (.exe)
	if runtime.GOOS != "windows" {
		return "Fichier téléchargé : " + path + " (l'installation automatique fonctionne sous Windows).", nil
	}
	var args []string
	message := "Application lancée."
	if kind == "installer" {
		args = append(args, "/S")
		message = "Installation lancée en silence. Retrouvez l'application dans le menu Démarrer."
	}
	cmd := exec.Command(path, args...)
	if err := cmd.Start(); err != nil {
		return "", err
	}
	go func() { _ = cmd.Wait() }()
	return message, nil
}

// ---------- Serveur HTTP local ----------

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func handler() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		data, err := uiFS.ReadFile("ui/index.html")
		if err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write(data)
	})

	mux.HandleFunc("/api/apps", func(w http.ResponseWriter, r *http.Request) {
		force := r.URL.Query().Get("force") == "1"
		apps, err := fetchApps(force)
		if err != nil {
			writeJSON(w, 502, map[string]string{"error": err.Error()})
			return
		}
		if apps == nil {
			apps = []App{}
		}
		inst := loadInstalled()
		outApps := make([]App, len(apps))
		copy(outApps, apps)
		for i := range outApps {
			outApps[i].Installed = inst[outApps[i].Repo]
		}
		writeJSON(w, 200, map[string]any{
			"apps": outApps, "os": runtime.GOOS, "user": githubUser,
			"self": fetchSelfInfo(force), "version": appVersion,
		})
	})

	mux.HandleFunc("/api/install", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, 405, map[string]string{"error": "méthode non autorisée"})
			return
		}
		var body struct {
			URL      string `json:"url"`
			Name     string `json:"name"`
			Platform string `json:"platform"`
			Kind     string `json:"kind"`
			Size     int64  `json:"size"`
			Repo     string `json:"repo"`
			Version  string `json:"version"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&body); err != nil {
			writeJSON(w, 400, map[string]string{"error": "requête invalide"})
			return
		}
		if !strings.HasPrefix(body.URL, "https://github.com/"+githubUser+"/") {
			writeJSON(w, 400, map[string]string{"error": "URL refusée"})
			return
		}
		base := filepath.Base(body.Name)
		lower := strings.ToLower(base)
		if base == "." || base == ".." || base != body.Name ||
			!(strings.HasSuffix(lower, ".exe") || strings.HasSuffix(lower, ".apk")) {
			writeJSON(w, 400, map[string]string{"error": "nom de fichier refusé"})
			return
		}
		if body.Platform != "windows" && body.Platform != "android" {
			writeJSON(w, 400, map[string]string{"error": "plateforme refusée"})
			return
		}
		if body.Kind != "installer" && body.Kind != "portable" && body.Kind != "apk" {
			writeJSON(w, 400, map[string]string{"error": "type refusé"})
			return
		}
		repo, version := strings.TrimSpace(body.Repo), strings.TrimSpace(body.Version)
		if repo != "" && !repoNameRe.MatchString(repo) {
			repo = ""
		}
		if version != "" && !versionTagRe.MatchString(version) {
			version = ""
		}
		job := startJob(body.URL, base, body.Platform, body.Kind, body.Size, repo, version)
		writeJSON(w, 200, job)
	})

	mux.HandleFunc("/api/selfupdate", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, 405, map[string]string{"error": "méthode non autorisée"})
			return
		}
		info := fetchSelfInfo(true)
		if !info.UpdateAvailable || info.ExeURL == "" {
			writeJSON(w, 200, map[string]any{"ok": false, "message": "Laver Store est déjà à jour."})
			return
		}
		if runtime.GOOS != "windows" {
			writeJSON(w, 200, map[string]any{"ok": false, "message": "La mise à jour automatique fonctionne sous Windows."})
			return
		}
		if err := startSelfUpdate(info); err != nil {
			writeJSON(w, 500, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, 200, map[string]any{"ok": true, "message": "Mise à jour de Laver Store… L'application redémarre."})
	})

	mux.HandleFunc("/api/job", func(w http.ResponseWriter, r *http.Request) {
		id := r.URL.Query().Get("id")
		j := getJob(id)
		if j.ID == "" {
			writeJSON(w, 404, map[string]string{"error": "tâche inconnue"})
			return
		}
		writeJSON(w, 200, j)
	})

	mux.HandleFunc("/api/quit", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, 405, map[string]string{"error": "méthode non autorisée"})
			return
		}
		writeJSON(w, 200, map[string]bool{"ok": true})
		go func() {
			time.Sleep(250 * time.Millisecond)
			os.Exit(0)
		}()
	})

	return mux
}

func openUI(url string) {
	if runtime.GOOS != "windows" {
		return
	}
	candidates := []string{
		filepath.Join(os.Getenv("ProgramFiles(x86)"), "Microsoft", "Edge", "Application", "msedge.exe"),
		filepath.Join(os.Getenv("ProgramFiles"), "Microsoft", "Edge", "Application", "msedge.exe"),
	}
	for _, exe := range candidates {
		if _, err := os.Stat(exe); err == nil {
			if err := exec.Command(exe, "--app="+url).Start(); err == nil {
				return
			}
		}
	}
	_ = exec.Command("rundll32", "url.dll,FileProtocolHandler", url).Start()
}

func main() {
	addr := "127.0.0.1:0"
	if len(os.Args) > 1 {
		if strings.Contains(os.Args[1], ":") {
			addr = os.Args[1]
		} else {
			addr = "127.0.0.1:" + os.Args[1]
		}
	}
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return
	}
	url := "http://" + ln.Addr().String() + "/"
	fmt.Println("Laver Store :", url)
	openUI(url)
	// Mise à jour automatique de Laver Store (Windows uniquement).
	go func() {
		if runtime.GOOS != "windows" {
			return
		}
		info := fetchSelfInfo(true)
		if info.UpdateAvailable && info.ExeURL != "" {
			_ = startSelfUpdate(info)
		}
	}()
	_ = http.Serve(ln, handler())
}
