<div align="center">

<img src="brand/baam-logo-pack-v1/png/app-icon/rounded/baam-app-icon-rounded-256.png" width="128" alt="لوگوی بام" />

# بام — Baam Messenger

<img src="brand/baam-logo-pack-v1/png/lockups/baam-lockup-fa-primary-512.png" width="320" alt="بام" />

**پیام‌رسان متن‌باز فارسی، خودمیزبان و سبک**

[![CI](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml/badge.svg)](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/frank-vpl/Baam)](https://github.com/frank-vpl/Baam/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Go](https://img.shields.io/badge/Go-1.27-00ADD8?logo=go&logoColor=white)](server/go.mod)
[![Android](https://img.shields.io/badge/Android-6%2B-3DDC84?logo=android&logoColor=white)](android)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](android)

[English](README.md) · [نصب](docs/INSTALL.fa.md) · [امکانات](docs/FEATURES.fa.md) · [API](docs/API.md) · [معماری](docs/ARCHITECTURE.fa.md)

<img src="brand/baam-logo-pack-v1/previews/baam-brand-overview.png" width="720" alt="نمای کلی برند بام" />

</div>

---

## بام چیست؟

**بام** یک پیام‌رسان کامل و متن‌باز است: سرور Go سریع و سبک + اپ اندروید Kotlin/Jetpack Compose با رابط فارسی راست‌به‌چپ و فونت وزیرمتن. روی سرور خودتان نصب می‌شود؛ داده‌ها دست خودتان است، بدون وابستگی به سرویس خارجی. دیتابیس PostgreSQL یا MariaDB به انتخاب شما، و باینری لینوکس آفلاین (amd64/arm64) بدون نیاز به اینترنت، گیت یا Go نصب می‌شود.

> نسخهٔ فعلی **0.4.13** است و نسخهٔ وب React/PWA در پوشهٔ `web/` قرار دارد (https://web.baamapp.org با API در https://api.baamapp.org)؛ امکانات اصلی در کد پیاده‌سازی شده‌اند، اما محصول نهایی ممیزی‌شده و آزموده‌شده روی همهٔ نسخه‌های اندروید نیست. رمزگذاری سرتاسری (E2EE) و تماس صوتی/تصویری هنوز پیاده‌سازی نشده‌اند. جزئیات دقیق در [معماری](docs/ARCHITECTURE.fa.md) و [اعتبارسنجی](docs/VALIDATION.md) آمده است.

## ✨ امکانات

| | قابلیت | توضیح |
|---|---|---|
| 🎨 | **رابط صیقل‌خورده (۰٫۲٫۱)** | خطای زیر هر فیلد فرم، دیالوگ تأیید برای همهٔ کارهای حساس، لایک/آن‌لایک قلب با دابل‌تپ، سوایپ برای پاسخ، جداکنندهٔ تاریخ، پخش ویس با موج صدا، کارت موقعیت/نظرسنجی/فایل، نمایشگر عکس تمام‌صفحه با زوم، نوار پایین چسبیده به کف صفحه، تم روشن/تیره/دستگاه و اصلاح کنتراست دکمه‌ها در تم تیره |
| 💬 | **چت، گروه و کانال** | عمومی یا خصوصی، جستجوی عمومی، عضویت با آیدی و دعوت با تأیید و رعایت حریم خصوصی |
| 🖼️ | **رسانهٔ کامل** | تا ۴ تصویر در یک پیام، ویدیو، ویس AAC، موزیک، سند با پسوند دلخواه و موقعیت، با کپشن |
| ↩️ | **تعامل با پیام** | پاسخ، فوروارد، ویرایش، حذف برای من/همه، سنجاق، واکنش، تیک خواندن و «در حال نوشتن» |
| 📊 | **نظرسنجی و استوری** | نظرسنجی کانال با رأی قابل تغییر، استوری ۲۴ساعته، اکسپلور با تأیید ادمین |
| 👥 | **مخاطب و پروفایل** | مخاطب با ایمیل/آیدی، مسدودسازی، آواتار فشرده‌شده در سرور |
| 🛡️ | **پنل مدیریت** | مدیریت کاربران، بن، نقش‌های سیستم با مجوز جزئی، تیک‌های رنگی کاربر/گروه/کانال |
| 🔔 | **اعلان** | FCM اختیاری + WebSocket زنده و صندوق ورودی ماندگار برای fallback |
| 🔐 | **امنیت** | TLS، رمز Argon2id، نشست قابل لغو، AES-GCM در ذخیره‌سازی، دانلود با کنترل دسترسی و HTTP Range |
| 🗄️ | **دیتابیس** | PostgreSQL یا MariaDB — انتخاب با شماست |
| 📦 | **نصب آفلاین** | باینری لینوکس amd64/arm64؛ Docker و systemd و Nginx آماده |

ثبت‌نام با ایمیل/رمز/نام/آیدی انجام می‌شود (بدون تأیید ایمیل و صفحهٔ فراموشی رمز). تاریخچه cursor-based است و پاک‌سازی پیام/فایل با preview و زمان‌بندی ساعتی انجام می‌شود.

## 🚀 شروع سریع

راهنمای کامل نصب آنلاین/آفلاین، ساخت ادمین و SSL: **[docs/INSTALL.fa.md](docs/INSTALL.fa.md)**

### ساخت سرور از سورس

Go 1.27.5 (کامپایلر آزموده‌شدهٔ این تحویل):

```bash
cd server
go mod download
go test ./...
go test -race ./...
cd ..
bash scripts/build-release.sh 0.4.13
```

SQLite فقط وابستگی تست است و گزینهٔ دیتابیس اجرایی نیست. بیلد انتشار `CGO_ENABLED=0` است و در CI تست‌های جداگانه با PostgreSQL و MariaDB هم تعریف شده‌اند.

> ⚠️ برای تست روی دیتابیس واقعی، `TEST_DB_DRIVER` و `TEST_DB_DSN` را تنظیم کنید؛ تست‌ها جدول‌ها را حذف و از نو ایجاد می‌کنند — هرگز از دیتابیس عملیاتی استفاده نکنید.

### ساخت اپ اندروید

JDK 17+، Android SDK 37، Build Tools 36.0.0، Gradle 9.4.1 و AGP 9.2.0 لازم است (minSdk 23، targetSdk 37):

```bash
cd android
./gradlew assembleFossDebug -PSERVER_URL=https://chat.example.com
./gradlew assembleGmsDebug \
  -PSERVER_URL=https://chat.example.com \
  -PFIREBASE_APP_ID=your-public-application-id \
  -PFIREBASE_API_KEY=your-public-api-key \
  -PFIREBASE_PROJECT_ID=your-project-id
```

آدرس سرور داخل خود اپ هم قابل تغییر است؛ نسخهٔ FOSS بدون سرویس‌های گوگل و نسخهٔ GMS با FCM ساخته می‌شود. تنظیمات عمومی Firebase جایگزین کلید خصوصی service account نیستند؛ کلید خصوصی فقط روی سرور می‌ماند.

## 📚 مستندات

| سند | توضیح |
|---|---|
| [نصب و راه‌اندازی](docs/INSTALL.fa.md) | نصب آنلاین/آفلاین، ادمین، SSL/Nginx |
| [امکانات](docs/FEATURES.fa.md) | وضعیت دقیق هر قابلیت |
| [API](docs/API.md) | قرارداد همهٔ endpointها و رویدادهای WebSocket |
| [معماری](docs/ARCHITECTURE.fa.md) | معماری، امنیت و محدودیت‌ها |
| [اعتبارسنجی](docs/VALIDATION.md) | نتایج ساخت و تست |
| [برند و لوگو](brand/baam-logo-pack-v1/README.fa.md) | پک کامل لوگو، آیکون‌ها و راهنمای استفاده |

## 🎨 برند

پک کامل لوگوی بام در [`brand/baam-logo-pack-v1/`](brand/baam-logo-pack-v1/) است: آیکون اپ در همهٔ اندازه‌ها، لاک‌آپ فارسی/انگلیسی، SVG و PNG، آیکون لانچر و اسپلش اندروید، فاوآیکون وب و فایل‌های چاپ.

<div align="center">
<img src="brand/baam-logo-pack-v1/png/lockups/baam-lockup-stacked-primary-512.png" width="240" alt="بام" />
</div>

## 🔐 ساخت و انتشار با GitHub Actions

workflow انتشار (`.github/workflows/release.yml`) دو خروجی می‌سازد: **APK یونیورسال امضاشدهٔ اندروید** و **tar آفلاین لینوکس بک‌اند**، همراه چک‌سام. برای امضای پایدار، workflow ساخت کی‌استور را اجرا و چهار سکرت کی‌استور را در Settings → Secrets → Actions ست کنید.

| Secret | کاربرد |
|---|---|
| `KEYSTORE_BASE64` | کی‌استور انتشار به‌صورت base64 |
| `KEYSTORE_PASSWORD` | رمز کی‌استور |
| `KEY_ALIAS` | نام کلید (پیش‌فرض `baam`) |
| `KEY_PASSWORD` | رمز کلید |
| `SERVER_URL` | آدرس پیش‌فرض سرور داخل اپ |
| `FIREBASE_APP_ID` | شناسهٔ اپ فایربیس برای پوش FCM |
| `FIREBASE_API_KEY` | کلید API فایربیس |
| `FIREBASE_PROJECT_ID` | شناسهٔ پروژهٔ فایربیس |

## ⚠️ دامنه و محدودیت‌ها

«امن» در این نسخه یعنی TLS، Argon2id، نشست قابل لغو، کنترل دسترسی و AES-GCM در ذخیره‌سازی؛ سرور کلید رمزگشایی دارد و E2EE پیاده‌سازی نشده است. خوشه‌بندی، چند ناحیه، ممیزی مستقل، تماس صوتی/تصویری، CDN/S3 و push تضمینی بدون سرویس سیستم در این تحویل نیستند و ادعای SLA یا میلیون‌ها اتصال هم‌زمان نمی‌شود.

## 🤝 مشارکت

Issue و Pull Request خوش‌آمد است. برای گزارش باگ، نسخهٔ سرور/اپ و مراحل بازتولید را بنویسید.

## 📄 مجوز

[MIT](LICENSE) — ساخته‌شده توسط [Hossein Pira](https://github.com/frank-vpl)
