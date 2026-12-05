# v2rayNG Fork — Project Context / Handoff

> این فایل خلاصهٔ زمینه برای شروع گفت‌وگوها و handoffهای بعدی است. منبع دستورالعمل مهندسی نیست و جایگزین AGENTS.md نمی‌شود. برای هر کار روی مخزن، ابتدا AGENTS.md ریشه و همهٔ راهنماهای scoped مرتبط را از commit هدف بخوانید.

## 1. Snapshot مخزن
- Repository: hadijafari60-crypto/v2rayNG
- مالک و تصمیم‌گیر نهایی: کاربر
- شاخهٔ کاری: work/home-screen-clean-2026-12-02
- HEAD در snapshot: b0febadd6f2bd861fbefc98ada925a49d98c21e4
- تاریخ snapshot: 2026-12-05
- fork master هنگام بررسی: edf254bec7cdb3bfe200c9f6d6158e212995bde8
- upstream 2dust/v2rayNG master هنگام بررسی: 45badfd54a1d78a96e5ff63c50f55d031399cdf3
- شاخه و fork master divergent هستند؛ GitHub compare تعداد ۱۲۷ commit جلو و ۱۴۸ commit عقب را گزارش کرد. بدون تصمیم صریح جدید merge/rebase یا تغییر master انجام نشود.
- Docker ممنوع است.

## 2. مرجعیت و همکاری امن
- کاربر مالک پروژه و تصمیم‌گیر نهایی است.
- فایل‌های AGENTS.md دستورالعمل‌های اجباری مخزن هستند. طبق AGENTS.md ریشه، فقط AGENTS.md منبع دستورالعمل مخزن است. این فایل و HEALTHY_MANAGER.md فقط context/spec هستند.
- در snapshot، blob SHA فایل AGENTS.md ریشه در شاخهٔ کاری و upstream/master یکسان بود: a6dbf65f8f43a62ee45999120c719c3292526909.
- راهنمای scoped سرویس در شاخهٔ کاری و upstream وجود دارد. راهنمای ریشه به V2rayNG/app/src/main/java/com/v2ray/ang/ui/AGENTS.md ارجاع می‌دهد، اما این مسیر هنگام بررسی در هر دو شاخه 404 بود. محتوای آن را حدس نزنید؛ پیش از تغییر کد UI، اگر همچنان موجود نیست، این ناسازگاری دستورالعمل را حل کنید.
- دسترسی شبکهٔ Git محلی قبلاً به‌علت DNS شکست خورد. GitHub API برای خواندن upstream و مقایسهٔ وضعیت شاخه استفاده شد؛ این معادل اجرای git fetch محلی نیست. اگر task آینده اجرای دقیق دستورات Git را لازم دارد، محیط محلی مناسب فراهم کنید یا راه‌حل مستند بگیرید؛ ادعا نکنید دستورات اجرا شده‌اند.
- در snapshot مستندات، هیچ تغییر کد، build، تست، CI dispatch یا تست دستگاه انجام نشده است.
- Docker ممنوع است. workflowهای CI، signing، secrets، release/publishing و تنظیمات مخزن بدون مجوز دقیق تغییر نکنند.
- branch، PR، merge یا push به master را از مجوزهای دیگر استنباط نکنید.
- روال پیش‌فرض: بررسی شاخه/فایل دقیق → خواندن AGENTS مرتبط → بررسی caller و تست → پیشنهاد تغییر محدود → اخذ مجوز لازم → اعمال فقط محدودهٔ مجاز → گزارش خروجی واقعی validation.

## 3. هدف محصول
تجربهٔ VPN پایدار با pool کوچک از سرورهای سریع و واقعاً واجد شرایط؛ حداقل‌کردن switch غیرضروری، مصرف دادهٔ موبایل، رقابت عملیات Core و اختلال در اتصال فعال.

اجزای اصلی:
- HealthyConnect: انتخاب اتصال، نگهداری Healthy، Verified و Guard.
- VerifiedDownloadWorker: تست عمیق دانلود مستقل برای یک کاندیدا.
- HomeScreen.kt: صفحهٔ اصلی و نمایش Picker.
- MmkvManager و ServerAffiliationInfo: ذخیرهٔ گروه/پروفایل و metadata تست.

## 4. تصمیم‌های پذیرفته‌شدهٔ Healthy Manager
مشخصات کامل و مقایسهٔ current/target در V2rayNG/HEALTHY_MANAGER.md است. خلاصه:
- Healthy مخزن کشف کاندیدا و Verified مخزن واجد شرایط است.
- حداکثر Verified برابر ۱۰.
- Picker پنج عضو برتر Verified را نشان می‌دهد؛ تا پنج عضو بعدی backup هستند.
- latency به‌تنهایی برای ورود به Verified کافی نیست.
- Deep test: هر دو نمونهٔ ۵۱۲ KiB موفق؛ میانگین throughput حداقل ۵ Mbps؛ stability برابر min/max حداقل ۰٫۷۰. میانگین TTFB و زمان تست ذخیره شوند؛ threshold برای TTFB تعریف نشده.
- build/refill خودکار: حداکثر ۲۰ تلاش در هر run؛ فقط قبول‌شده‌های Deep test وارد Verified شوند؛ ساخت اولیه و maintenance از یک qualification استفاده کنند.
- pool قبلی در refresh ناموفق/لغوشده حفظ شود؛ نتایج stage و سپس امن منتشر شوند؛ پروفایل فعال حفظ شود.
- تست دستی: حداکثر ۱۰ Verified فعلی به ترتیب latency صعودی؛ توقف فوری پس از ۵ قبولی. اگر پس از بررسی هر ۱۰ مورد کمتر از ۵ قبول شدند، فقط قبول‌شده‌ها بمانند؛ Healthy تست‌نشده جای خالی را پر نکند.
- پس از نتیجهٔ دستی کمتر از پنج، refill مستقل پس‌زمینه از Healthy با همان Deep test شروع شود.
- Guard: شکست اول باعث switch نشود؛ ۲۰ ثانیه صبر و همان سرور دوباره probe شود. اگر بازیابی شد بماند؛ اگر شکست دوم و اینترنت underlying معتبر بود، داخل Picker set پنج‌تایی failover کند. نبود اینترنت معتبر نباید سرور را bad کند یا switch ایجاد کند.
- پس از exhausted شدن پنج کاندیدای Picker، اعلان deduplicate شود و اولین backup واجد شرایط و قابل‌استفادهٔ Verified انتخاب شود.
- انتخاب دستی کاربر محترم باشد؛ Guard بدون مسیر تأیید خرابی override نکند.
- Guard، تست دستی، refill و maintenance باید cancellation، مالکیت، timeout، cleanup و نتیجهٔ دیررس را هماهنگ کنند.
- payload دستی حدود ۱۰ MiB و اجرای خودکار حدود ۲۰ MiB به‌علاوهٔ سربار شبکه است؛ این‌ها سقف payload هستند، نه کل ترافیک.

جزئیات باز که نباید حدس زده شوند:
1. ترتیب دقیق deterministic ranking بین throughput، stability، TTFB و latency.
2. cadence/trigger نهایی refill خودکار برای تعادل freshness و مصرف داده.
3. سازگاری حداقل فاصلهٔ switch فعلی ۶۰ ثانیه با retry/failover مورد توافق ۲۰ ثانیه‌ای.
4. event identity/cooldown دقیق برای اعلان exhausted pool.

## 5. وضعیت پیاده‌سازی در snapshot
کد هنوز همهٔ تصمیم‌های بالا را پیاده‌سازی نکرده است. در b0febadd:
- سقف Healthy برابر ۵۰ و سقف Verified برابر ۱۵ است.
- refresh خودکار Verified تا ۲۰ کاندیدای Healthy را با سه latency probe و VerifiedScoring می‌سنجد؛ Deep download qualification اجرا نمی‌شود.
- VerifiedScoring به سه probe مثبت، median حداکثر ۴۰۰۰ ms و jitter حداکثر max(500 ms, median / 2) نیاز دارد.
- تست دستی دانلود تا ۸ Verified را می‌سنجد، speed/stability/TTFB/time را ذخیره و نتایج را مرتب می‌کند؛ threshold قبولی ۵ Mbps/۰٫۷۰ ندارد و refill از Healthy شروع نمی‌کند.
- Picker تا پنج Verified نشان می‌دهد اما در نبود آن به Healthy fallback می‌کند.
- Guard دو شکست با فاصلهٔ ۴ ثانیه را تأیید و سرور بعدی را از Healthy انتخاب می‌کند. تأخیر probe اول ۱۵ ثانیه، فاصلهٔ عادی ۲۰ ثانیه، حداقل فاصلهٔ switch شصت ثانیه و bad mark ده دقیقه است.
- refresh با candidate خالی می‌تواند pool موجود را پاک کند (به‌جز پروفایل انتخاب‌شده)؛ این باید برای معیار حفظ pool تغییر کند.
- تست‌های موجود: HealthyRankingTest، RefreshPolicyTest، TrafficStatsConfigTest و VerifiedScoringTest. معیار هدف تست‌های بیشتری می‌خواهد که در HEALTHY_MANAGER.md آمده‌اند.

رفتار هدف را تا زمانی که کد، تست، CI و در موارد لازم تست دستگاه آن را ثابت نکرده‌اند، پیاده‌سازی‌شده معرفی نکنید.

## 6. اصول validation
- برای تغییر مستندات، AGENTS.md ریشه اجرای git diff --check را لازم می‌داند.
- برای تغییر Kotlin/Java production، تست مربوط به رفتار تغییرکرده، :app:testPlaystoreDebugUnitTest و :app:compilePlaystoreDebugKotlin لازم‌اند.
- تغییر service lifecycle/native/network ممکن است تست emulator یا دستگاه واقعی هم بخواهد؛ AGENTS.md ریشه و scoped را بررسی کنید.
- CI سبز تست دستگاه نیست؛ APK build هم runtime verification نیست.
- موارد اجرا‌نشده با برچسب Not run و فرمان/سناریو و دلیل گزارش شوند. خروجی تست جعل نشود.

## 7. فایل‌های شروع بررسی Healthy Manager
- AGENTS.md
- V2rayNG/app/src/main/java/com/v2ray/ang/healthy/HealthyConnect.kt
- V2rayNG/app/src/main/java/com/v2ray/ang/healthy/VerifiedDownloadWorker.kt
- V2rayNG/app/src/main/java/com/v2ray/ang/healthy/VerifiedScoring.kt
- V2rayNG/app/src/main/java/com/v2ray/ang/healthy/HealthyRanking.kt
- V2rayNG/app/src/main/java/com/v2ray/ang/ui/mobile/main/component/HomeScreen.kt
- V2rayNG/app/src/main/java/com/v2ray/ang/dto/entities/ServerAffiliationInfo.kt
- V2rayNG/app/src/test/java/com/v2ray/ang/healthy/
- V2rayNG/HEALTHY_MANAGER.md

این فهرست کامل call graph نیست؛ پیش از تغییر رفتار، همهٔ callerها، مسیرهای ذخیره‌سازی، UI strings/locales و lifecycle ownerها بررسی شوند.
