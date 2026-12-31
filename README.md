<div align="center">

<img src="brand/baam-logo-pack-v1/png/app-icon/rounded/baam-app-icon-rounded-256.png" width="128" alt="Baam logo" />

# بام — Baam Messenger

<img src="brand/baam-logo-pack-v1/png/lockups/baam-lockup-fa-primary-512.png" width="320" alt="Baam" />

**پیام‌رسان متن‌باز فارسی، خودمیزبان و سبک**
**An open-source, self-hosted Persian messenger**

[![CI](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml/badge.svg)](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/frank-vpl/Baam)](https://github.com/frank-vpl/Baam/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Go](https://img.shields.io/badge/Go-1.27-00ADD8?logo=go&logoColor=white)](server/go.mod)
[![Android](https://img.shields.io/badge/Android-6%2B-3DDC84?logo=android&logoColor=white)](android)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](android)

[فارسی](README.fa.md) · [نصب](docs/INSTALL.fa.md) · [امکانات](docs/FEATURES.fa.md) · [API](docs/API.md) · [معماری](docs/ARCHITECTURE.fa.md)

</div>

---

## بام چیست؟

**بام** یک پیام‌رسان کامل و متن‌باز است: سرور Go سریع و سبک + اپ اندروید Kotlin/Jetpack Compose با رابط فارسی راست‌به‌چپ و فونت وزیرمتن. روی سرور خودتان نصب می‌شود؛ داده‌ها دست خودتان است، بدون وابستگی به سرویس خارجی. دیتابیس PostgreSQL یا MariaDB به انتخاب شما، و باینری لینوکس آفلاین (amd64/arm64) بدون نیاز به اینترنت، گیت یا Go نصب می‌شود.

## ✨ امکانات

- 💬 **چت خصوصی، گروه و کانال** — عمومی یا خصوصی، جستجوی عمومی، عضویت با آیدی و دعوت با تأیید
- 🖼️ **رسانه کامل** — تا ۴ تصویر در یک پیام، ویدیو، ویس، موزیک، سند و موقعیت، با کپشن
- ↩️ پاسخ، فوروارد، ویرایش، حذف برای من/همه، سنجاق، واکنش، تیک خواندن و «در حال نوشتن»
- 📊 نظرسنجی کانال، استوری ۲۴ساعته، اکسپلور با تأیید ادمین، گزارش و رسیدگی
- 👥 مخاطب با ایمیل/آیدی، مسدودسازی، پروفایل و آواتار
- 🛡️ **پنل مدیریت** — مدیریت کاربران، بن، نقش‌های سیستم با مجوز جزئی، تیک‌های رنگی کاربر/گروه/کانال
- 🔔 اعلان FCM اختیاری + WebSocket زنده و صندوق ورودی ماندگار
- 🔐 TLS، رمز عبور Argon2id، نشست قابل لغو، رمزگذاری AES-GCM در ذخیره‌سازی و دانلود با کنترل دسترسی و HTTP Range
- 🗄️ PostgreSQL یا MariaDB — انتخاب با شماست
- 📦 نصب آفلاین لینوکس؛ Docker و systemd و Nginx آماده

> نسخهٔ فعلی **0.1.0** است. رمزگذاری سرتاسری (E2EE) و تماس صوتی/تصویری هنوز پیاده‌سازی نشده‌اند؛ جزئیات دقیق دامنه و محدودیت‌ها در [معماری](docs/ARCHITECTURE.fa.md) و [اعتبارسنجی](docs/VALIDATION.md) آمده است.

## 🚀 شروع سریع

راهنمای کامل نصب آنلاین/آفلاین، ساخت ادمین و SSL: **[docs/INSTALL.fa.md](docs/INSTALL.fa.md)**

ساخت سرور از سورس:

```bash
cd server
go mod download
go test ./...
cd ..
bash scripts/build-release.sh 0.1.0
```

ساخت اپ اندروید (JDK 17+، Android SDK 37):

```bash
cd android
./gradlew assembleFossDebug -PSERVER_URL=https://chat.example.com
```

آدرس سرور داخل خود اپ هم قابل تغییر است؛ نسخهٔ FOSS بدون سرویس‌های گوگل و نسخهٔ GMS با FCM ساخته می‌شود.

## 📚 مستندات

| سند | توضیح |
|---|---|
| [نصب و راه‌اندازی](docs/INSTALL.fa.md) | نصب آنلاین/آفلاین، ادمین، SSL/Nginx |
| [امکانات](docs/FEATURES.fa.md) | وضعیت دقیق هر قابلیت |
| [API](docs/API.md) | قرارداد همهٔ endpointها و رویدادهای WebSocket |
| [معماری](docs/ARCHITECTURE.fa.md) | معماری، امنیت و محدودیت‌ها |
| [اعتبارسنجی](docs/VALIDATION.md) | نتایج ساخت و تست |

## 🤝 مشارکت

Issue و Pull Request خوش‌آمد است. برای گزارش باگ، نسخهٔ سرور/اپ و مراحل بازتولید را بنویسید.

## 📄 مجوز

[MIT](LICENSE) — ساخته‌شده توسط [Hossein Pira](https://github.com/frank-vpl)


## 🔐 ساخت و انتشار با GitHub Actions

workflow انتشار (`.github/workflows/release.yml`) با ورودی‌های `version`/`publish`/`prerelease` اجرا می‌شود و دو خروجی می‌سازد: **APK یونیورسال امضاشدهٔ اندروید** و **tar آفلاین لینوکس بک‌اند** (`baam-<version>-offline-linux.tar.gz`)، همراه چک‌سام.

برای امضای پایدار، اول workflow ساخت کی‌استور (`.github/workflows/keystore.yml`) را اجرا کنید، آرتیفکت یک‌روزه را دانلود کنید و چهار مقدار `secrets.txt` را در **Settings → Secrets and variables → Actions** بگذارید؛ بعد آرتیفکت را حذف کنید. اگر سکرت کی‌استور نباشد، انتشار با کی‌استور موقت CI امضا می‌شود و امضا در انتشار بعدی عوض می‌شود.

| Secret | کاربرد |
|---|---|
| `KEYSTORE_BASE64` | کی‌استور انتشار به‌صورت base64 |
| `KEYSTORE_PASSWORD` | رمز کی‌استور |
| `KEY_ALIAS` | نام کلید (پیش‌فرض `baam`) |
| `KEY_PASSWORD` | رمز کلید |
| `SERVER_URL` | آدرس پیش‌فرض سرور داخل اپ (مثلاً `https://chat.example.com`) |
| `FIREBASE_APP_ID` | شناسهٔ اپ فایربیس برای پوش FCM |
| `FIREBASE_API_KEY` | کلید API فایربیس |
| `FIREBASE_PROJECT_ID` | شناسهٔ پروژهٔ فایربیس |

اگر هر سه سکرت فایربیس ست باشند نسخهٔ GMS با FCM ساخته می‌شود، وگرنه نسخهٔ FOSS بدون سرویس‌های گوگل. آدرس سرور داخل خود اپ هم قابل تغییر است.
