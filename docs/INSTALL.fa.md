# نصب بام روی لینوکس

نسخهٔ فعلی برای Linux amd64 و arm64 باینری مستقل دارد. فایل اجرایی به Go، گیت، Node یا دانلود کتابخانه در زمان اجرا نیاز ندارد. اسکریپت نصب برای Ubuntu 24.04 و 26.04 با systemd نوشته شده است؛ اجرای نصب روی خود این دو توزیع در این محیط انجام نشده است.

## نصب آفلاین

پیش‌نیازها را وقتی اینترنت دارید آماده کنید: PostgreSQL یا MariaDB، و در صورت نیاز Nginx، گواهی TLS معتبر و ca-certificates. فایل tar.gz انتشار را به سرور منتقل کنید. پایگاه داده باید از قبل نصب و در حال اجرا باشد. بستهٔ انتشار، سرور PostgreSQL/MariaDB، Nginx یا مخزن بسته‌های Ubuntu را همراه ندارد.

```bash
tar -xzf baam-0.1.0-offline-linux.tar.gz
cd baam-0.1.0-offline
sudo bash scripts/install-offline.sh
```

اسکریپت checksums را بررسی می‌کند، معماری را تشخیص می‌دهد، کاربر سرویس می‌سازد، باینری را در `/opt/baam/baam` نصب می‌کند، تنظیمات را در `/etc/baam/baam.env` با دسترسی 0600 می‌نویسد، migration را اجرا می‌کند و امکان ساخت ادمین را می‌دهد. برای نصب مجدد، فایل تنظیمات و MASTER_KEY موجود حفظ می‌شود. نصب‌کننده هیچ دستور دانلود یا apt ندارد.

DSN هنگام نصب مخفی خوانده می‌شود. مثال‌ها:

```text
PostgreSQL:
host=127.0.0.1 port=5432 user=baam password=YOUR_PASSWORD dbname=baam sslmode=disable TimeZone=UTC

MariaDB:
baam:YOUR_PASSWORD@tcp(127.0.0.1:3306)/baam?charset=utf8mb4&parseTime=true&loc=UTC
```

`sslmode=disable` برای اتصال محلی loopback است. برای دیتابیس روی دستگاه دیگر، TLS معتبر و تنظیمات اعتبارسنجی مناسب همان درایور را استفاده کنید. در DSN ماریا، رمزهای حاوی نویسه‌های مخصوص DSN باید مطابق مستندات go-sql-driver/mysql تنظیم شوند.

## آماده‌سازی دیتابیس در حالت آنلاین

یکی از دو مسیر را انتخاب کنید. رمز نمونه را عوض کنید.

PostgreSQL:

```bash
sudo apt update
sudo apt install postgresql
sudo -u postgres psql
```

در psql:

```sql
CREATE USER baam WITH PASSWORD 'REPLACE_WITH_STRONG_PASSWORD';
CREATE DATABASE baam OWNER baam ENCODING 'UTF8';
\q
```

MariaDB:

```bash
sudo apt update
sudo apt install mariadb-server
sudo mariadb
```

در کنسول دیتابیس:

```sql
CREATE DATABASE baam CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'baam'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_STRONG_PASSWORD';
GRANT ALL PRIVILEGES ON baam.* TO 'baam'@'127.0.0.1';
FLUSH PRIVILEGES;
```

برای حالت آفلاین کامل، بسته‌های سیستم‌عامل و وابستگی‌هایشان را روی دستگاه هم‌نسخه و هم‌معماری آماده و منتقل کنید، یا از قبل دیتابیس را نصب کنید. این کار مستقل از باینری بک‌اند است.

## اجرای دستی بدون نصب سرویس

فایل `deploy/baam.env.example` را کپی و مقادیرش را تکمیل کنید. MASTER_KEY را فقط برای نصب تازه تولید کنید.

```bash
chmod +x bin/baam-linux-amd64
bin/baam-linux-amd64 keygen
bin/baam-linux-amd64 --env-file ./baam.env migrate
bin/baam-linux-amd64 --env-file ./baam.env admin --email admin@example.com --username admin --name 'مدیر'
bin/baam-linux-amd64 --env-file ./baam.env serve
```

رمز ادمین از stdin خوانده می‌شود. برای ورود تعاملی با عدم نمایش رمز، از نصب‌کننده استفاده کنید. در اتوماسیون می‌توانید BAAM_ADMIN_PASSWORD را از secret manager وارد محیط همان فرایند کنید؛ آن را در آرگومان فرمان قرار ندهید.

## Nginx و TLS؛ دستی

در تنظیمات زیر `chat.example.com` را با دامنهٔ خود عوض کنید. رکورد DNS و دسترسی پورت‌های 80 و 443 باید آماده باشد. هیچ‌یک از این فرمان‌ها توسط نصب‌کننده اجرا نمی‌شود.

```bash
sudo apt install nginx certbot
sudo mkdir -p /var/www/letsencrypt
sudo cp deploy/nginx-bootstrap.conf /etc/nginx/sites-available/baam
sudo nano /etc/nginx/sites-available/baam
sudo ln -s /etc/nginx/sites-available/baam /etc/nginx/sites-enabled/baam
sudo nginx -t
sudo systemctl reload nginx
sudo certbot certonly --webroot -w /var/www/letsencrypt -d chat.example.com
sudo cp deploy/nginx.conf /etc/nginx/sites-available/baam
sudo nano /etc/nginx/sites-available/baam
sudo nginx -t
sudo systemctl reload nginx
sudo certbot renew --dry-run
```

گواهی اولیه و تمدید عمومی به اینترنت نیاز دارد. در شبکهٔ جداشده باید گواهی معتبر از قبل فراهم و به‌موقع جایگزین شود. برنامهٔ اندروید فقط HTTPS معتبر را قبول می‌کند. پورت Go به‌صورت پیش‌فرض فقط روی 127.0.0.1 باز است. proxy باید X-Real-IP را خودش بازنویسی کند؛ TRUST_PROXY فقط برای proxy روی loopback فعال شود.

## فایربیس و حالت بدون گوگل

بک‌اند با خالی بودن FIREBASE_CREDENTIALS و FIREBASE_PROJECT بدون فایربیس کار می‌کند. برای FCM، فایل service-account را در مسیر خصوصی قرار دهید و مسیرش را در env تنظیم کنید. کاربر سرویس باید بتواند فقط همان فایل را بخواند؛ کلید آن را داخل سورس یا APK نگذارید. FIREBASE_PROJECT شناسه پروژه است.

نسخهٔ `foss` اندروید هیچ وابستگی Firebase ندارد. نسخهٔ `gms` با گزینه‌های عمومی پروژهٔ Firebase و دسترسی Google Play Services، دستگاه را ثبت می‌کند. هر دو از WebSocket Go و inbox دوره‌ای استفاده می‌کنند. حداقل فاصلهٔ دوره‌ای WorkManager پانزده دقیقه است و زمان اجرا را سیستم‌عامل تعیین می‌کند؛ در Doze، محدودیت باتری، قطع ارتباط، بستن اجباری یا نبود مجوز اعلان، ارسال فوری تضمین نمی‌شود. FCM هم به ارتباط اینترنتی با گوگل نیاز دارد.

## بکاپ و ارتقا

از سه مورد با هم بکاپ بگیرید: دیتابیس، `/var/lib/baam/media` و MASTER_KEY موجود در env. کلید را جدا از بکاپ عمومی سورس نگه دارید. بدون این کلید، محتوای رمزگذاری‌شده بازیابی نمی‌شود. تعویض مقدار env به‌تنهایی روش چرخش کلید نیست و دادهٔ قبلی را ناخوانا می‌کند.

برای بکاپ سازگار، سرویس را موقتاً متوقف کنید، dump دیتابیس و کپی فایل‌ها/کلید را بگیرید و دوباره راه‌اندازی کنید. از pg_dump یا mariadb-dump متناسب با دیتابیس انتخابی استفاده کنید. تغییر نوع دیتابیس به انتقال صریح داده‌ها و فایل‌ها نیاز دارد؛ تغییر DB_DRIVER به‌تنهایی migration بین دو موتور نیست.

```bash
sudo systemctl stop baam
# dump database and copy media + private configuration
sudo systemctl start baam
sudo journalctl -u baam -n 100 --no-pager
curl http://127.0.0.1:8080/healthz
```

قبل از اجرای نسخهٔ جدید بکاپ بگیرید. نصب‌کننده باینری قبلی را به baam.previous کپی می‌کند ولی rollback اسکیما را خودکار انجام نمی‌دهد. migration برای ایجاد/افزودن جدول و ستون‌های نسخهٔ اول است؛ برای تغییرات مخرب آینده باید migration نسخه‌دار نوشته شود.

## Docker اختیاری؛ از سورس

مسیر نصب باینری بالا به Docker احتیاج ندارد. در صورت انتخاب Docker، ابتدا imageهای دیتابیس و برنامه را با اینترنت آماده کنید. فایل compose مناسب را در سورس انتخاب کنید و پیش از اجرای API، migration و ساخت مدیر را انجام دهید. مثال PostgreSQL:

```bash
read -rsp 'Database password: ' DB_PASSWORD; printf '\n'; export DB_PASSWORD
export MASTER_KEY=$(dist/bin/baam-linux-amd64 keygen)
docker compose -f deploy/compose.postgres.yml up -d db
docker compose -f deploy/compose.postgres.yml build api
docker compose -f deploy/compose.postgres.yml run --rm api migrate
docker compose -f deploy/compose.postgres.yml run --rm -it api admin --email admin@example.com --username admin --name 'مدیر'
docker compose -f deploy/compose.postgres.yml up -d api
```

برای MariaDB فایل compose.mariadb.yml را انتخاب و DB_ROOT_PASSWORD را هم از ورودی مخفی تنظیم کنید. imageهای دیتابیس در پورت عمومی منتشر نمی‌شوند. برای استفادهٔ آفلاین از کانتینرها، imageهای لازم را روی دستگاه هم‌معماری با `docker save` صادر و روی سرور با `docker load` وارد کنید؛ tar انتشار باینری این imageها را شامل نمی‌شود.

روی Android 6، سازگاری زنجیرهٔ TLS دامنه با trust store قدیمی دستگاه را نیز جدا آزمایش کنید. برنامه اعتبارسنجی TLS یا hostname را غیرفعال نمی‌کند؛ ممکن است برای دستگاه‌های قدیمی به گواهی با زنجیرهٔ سازگار یا به‌روزرسانی trust store سیستم نیاز باشد.
