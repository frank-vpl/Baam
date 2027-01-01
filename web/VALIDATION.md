# Validation for this archive

Verified on 2027-01-01. Results describe the supplied source and built files.

| Check | Result |
| --- | --- |
| TypeScript compiler (`tsc -b`) | Passed |
| Production Vite build | Passed |
| Versioned service-worker generation | Passed; 24 local shell files |
| Functional web tests (`npm test`) | 8 passed, 0 failed |
| Production dependency audit (`npm audit --omit=dev`) | 0 reported vulnerabilities at validation time |
| Backend `go test ./...` with browser patch, Go 1.27.5 | Passed for `baam/cmd/baam` and `baam/internal/app` |
| Compatibility patch against clean upstream commit `c822fee1fcf644c160c35f34dd03b38f15986bcc` | `git apply --check` passed |
| Real Nginx syntax test with your domain/certificates | Must be run on your server; Nginx is not installed in the build environment |
| Interactive browser / visual QA | Not completed: automated review blocked the private site's redirect to OpenAI authentication |
| Native iOS install, microphone and device behavior | Not tested on an iOS device |

Web tests cover English installation identity, real icon dimensions, precache file existence, update consent, offline shell navigation, exclusion of API/authenticated/external requests from the service-worker cache, server URL validation, bearer headers/no-store/credential exclusion, and structured API errors.

The Go test run used the repository's SQLite test harness. Separate PostgreSQL/MariaDB service integration tests were not run in this environment. No existing production server, real user account, existing deployment or GitHub default branch was modified.

The public deployment defaults to a labelled local demo; the ZIP is suitable for self-hosting with your existing Go backend and the supplied Nginx configuration. Features requiring a backend are not claimed as live-tested against a production Baam account.
