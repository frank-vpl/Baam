# افزودن لوگوها به اپ اندروید بام

## Launcher و Adaptive Icon

محتویات `android/res/` این بسته را داخل `app/src/main/res/` پروژه کپی کنید. در AndroidManifest.xml، ویژگی‌های آیکون application را به این دو مقدار تنظیم کنید:

```xml
android:icon="@mipmap/ic_launcher"
android:roundIcon="@mipmap/ic_launcher_round"
```

- نسخه‌های قدیمی‌تر از API 26 از PNGهای تراکم‌دار استفاده می‌کنند.
- API 26 به بعد از لایهٔ برداری foreground و زمینهٔ رنگی استفاده می‌کند.
- API 33 به بعد فایل Monochrome هم دارد تا Launcher سازگار بتواند Themed Icon را نمایش دهد.
- فایل `drawable/ic_baam.xml` برای سازگاری با نام آیکون قبلی پروژه هم ارائه شده است.

لایه‌های Adaptive با کادر ۱۰۸dp ساخته شده‌اند و نشان در محدودهٔ امن مرکزی نگه داشته شده است. لایهٔ foreground زمینهٔ شفاف دارد؛ زمینهٔ سبز جداست. به این لایه سایه یا کادر جدید اضافه نکنید.

## اعلان

برای اعلان محلی Kotlin:

```kotlin
.setSmallIcon(R.drawable.ic_baam_notification)
```

در application برای اعلان‌هایی که Firebase نمایش می‌دهد:

```xml
<meta-data
    android:name="com.google.firebase.messaging.default_notification_icon"
    android:resource="@drawable/ic_baam_notification" />
```

این آیکون سفیدِ شفاف و مخصوص small icon اعلان است. آیکون رنگی Launcher را برای small icon استفاده نکنید.

## اسپلش Android 12 به بعد

این itemها را به theme موجود برنامه در `values-v31` اضافه کنید:

```xml
<item name="android:windowSplashScreenBackground">@color/baam_brand_green</item>
<item name="android:windowSplashScreenAnimatedIcon">@drawable/ic_baam_splash</item>
```

فایل splash-theme-snippet.xml یک نمونه است؛ نام theme را با ساختار پروژه هماهنگ کنید. PNGهای portrait موجود در png/splash نمونهٔ چیدمان‌اند؛ برای اسپلش سیستمی از resource برداری استفاده کنید.

## فایل فروشگاه

`play-store/baam-play-store-512.png` فایل مربعی ۵۱۲ پیکسل با زمینهٔ کامل است. گوشه‌گرد و سایهٔ فروشگاه روی آن پخته نشده است. Feature Graphic نیز در همان پوشه قرار دارد. پیش از ارسال، اطلاعات فهرست فروشگاه را مطابق پروژهٔ خود تکمیل کنید.

## منابع اندازه‌ها

- https://developer.android.com/develop/ui/compose/system/icon_design_adaptive
- https://developer.android.com/distribute/google-play/resources/icon-design-specifications
- https://support.google.com/googleplay/android-developer/answer/9866151
