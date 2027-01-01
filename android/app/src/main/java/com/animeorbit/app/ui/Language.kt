package com.animeorbit.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.animeorbit.app.OrbitApp

val LocalOrbitLanguage = staticCompositionLocalOf { "en" }
fun tr(app: OrbitApp, english: String, arabic: String): String = if (app.library.value.settings.language == "ar") arabic else english
@Composable
fun uiText(text: String): String = if (LocalOrbitLanguage.current == "ar") ARABIC[text] ?: text else text

private val ARABIC = mapOf(
    "Saved" to "المحفوظات", "Earlier" to "قبل ذلك",
    "New episodes" to "حلقات جديدة", "Latest episodes" to "أحدث الحلقات", "This season" to "هذا الموسم", "Most viewed" to "الأكثر مشاهدة",
    "Movies" to "الأفلام", "History" to "السجل", "Watch" to "المشاهدة", "Discover" to "اكتشف", "My library" to "مكتبتي", "Offline" to "بدون إنترنت",
    "Favorites" to "المفضلة", "Search" to "بحث", "Open menu" to "فتح القائمة", "Collapse" to "طي", "Expand" to "توسيع", "update" to "تحديث",
    "Airs today" to "يعرض اليوم", "Site" to "الموقع", "Browse & filters" to "تصفح وتصفية",
    "Home" to "الرئيسية", "Browse" to "تصفح", "Schedule" to "الجدول", "Library" to "المكتبة", "Downloads" to "التحميلات",
    "Settings" to "الإعدادات", "Updates" to "التحديثات", "Playback" to "التشغيل", "Appearance" to "المظهر", "Backup" to "النسخ الاحتياطي", "About" to "حول التطبيق",
    "Watching" to "أشاهد حالياً", "Planning" to "أخطط للمشاهدة", "Completed" to "مكتمل", "On hold" to "متوقف مؤقتاً", "Dropped" to "متروك", "Rewatching" to "إعادة مشاهدة", "All" to "الكل",
    "Continue watching" to "متابعة المشاهدة", "New for you" to "جديد لك", "Search anime and movies" to "ابحث عن أنمي أو فيلم", "Search movies" to "ابحث عن فيلم", "Search anime" to "ابحث عن أنمي",
    "Could not reach WitAnime" to "تعذر الاتصال بالموقع", "Retry" to "إعادة المحاولة", "Back" to "رجوع", "Cancel" to "إلغاء", "Save" to "حفظ", "Done" to "تم", "Clear" to "مسح", "Any" to "الكل",
    "Your library is empty" to "مكتبتك فارغة", "Open an anime and tap Follow to add it here." to "افتح أنمي وأضفه إلى مكتبتك.",
    "Refresh" to "تحديث", "Genres" to "التصنيفات", "Sort" to "الترتيب", "Year" to "السنة", "Status" to "الحالة", "Type" to "النوع", "Season" to "الموسم", "Country" to "البلد", "Version" to "النسخة", "Source" to "المصدر",
    "Find a genre" to "ابحث عن تصنيف", "No results" to "لا توجد نتائج", "Try other words or fewer filters." to "جرّب كلمات أخرى أو قلّل التصفية.", "Search failed" to "تعذر البحث", "Search WitAnime" to "البحث في الموقع", "Try a shorter or different title." to "جرّب عنواناً أقصر أو مختلفاً.",
    "Seasons & related" to "المواسم والأعمال المرتبطة", "You may also like" to "قد يعجبك أيضاً", "Trailer" to "الإعلان", " Trailer" to " الإعلان", "＋ Follow" to "＋ إضافة إلى المكتبة",
    "Add to library" to "إضافة إلى المكتبة", "Move in library" to "تغيير حالة المشاهدة", "Remove from library" to "إزالة من المكتبة", "Rate" to "تقييم", "No rating" to "بلا تقييم", "Add note" to "إضافة ملاحظة", "Note" to "ملاحظة",
    "Alerts on" to "التنبيهات مفعلة", "Alerts off" to "التنبيهات متوقفة", "Mark watched" to "تمت المشاهدة", "Mark unwatched" to "لم تتم المشاهدة", "Download" to "تحميل", "Play" to "تشغيل",
    "No episodes listed yet." to "لا توجد حلقات بعد.", "Nothing on this day" to "لا توجد عروض لهذا اليوم", "No downloads yet" to "لا توجد تحميلات بعد", "Open an anime and tap Download. Episodes are saved for watching offline." to "افتح أنمي واضغط تحميل لمشاهدته دون إنترنت.",
    "Preparing" to "قيد التحضير", "Downloading" to "جارٍ التحميل", "Ready to watch" to "جاهز للمشاهدة", "Failed" to "فشل", "Delete this download?" to "حذف هذا التحميل؟", "Delete" to "حذف",
    "Preferred quality" to "الجودة المفضلة", "Play the next episode automatically" to "تشغيل الحلقة التالية تلقائياً", "Open the player in landscape" to "فتح المشغل أفقياً", "Prefer the dubbed version when there is one" to "تفضيل النسخة المدبلجة إن توفرت",
    "Picture enhancement" to "تحسين الصورة", "Skip button" to "زر التخطي", "Server order (the first one that plays natively wins)" to "ترتيب السيرفرات (الأولوية للمشغل الأصلي)", "AMOLED pure black" to "سواد كامل لشاشات AMOLED",
    "Download new episodes automatically" to "تحميل الحلقات الجديدة تلقائياً", "Only on Wi-Fi" to "على الشبكات غير المحدودة فقط", "Download method" to "طريقة التحميل", "Stream (fast, in the app)" to "البث (داخل التطبيق)", "File hosts (MP4 file)" to "سيرفرات الملفات", "Download connections" to "اتصالات التحميل",
    "Host order (Send always asks you to solve a check, so it stays last)" to "ترتيب سيرفرات التحميل (Send أخيراً لأنه يحتاج تحققاً)", "New-episode alerts" to "تنبيهات الحلقات الجديدة", "New-episode notifications (checked every 15 minutes)" to "تنبيهات الحلقات الجديدة (فحص دوري كل 15 دقيقة)",
    "Check now" to "افحص الآن", "Notification settings" to "إعدادات التنبيهات", "Allow background activity" to "السماح بالعمل في الخلفية", "Export" to "تصدير", "Import" to "استيراد", "Import also accepts the Anime Orbit extension's backup file." to "يمكن أيضاً استيراد نسخة إضافة Anime Orbit.",
    "Audio: automatic" to "الصوت: تلقائي", "Subtitles off" to "إيقاف الترجمة", "fit" to "احتواء", "fill" to "ملء الشاشة", "stretch" to "تمديد", "original" to "تمديد", "Original" to "أصلي", "Sharpen" to "حدة", "Sharp+" to "حدة قوية",
    "Unwatched" to "غير المشاهد", "Title" to "العنوان", "Rating" to "التقييم", "Recent" to "الأحدث", "See all" to "عرض الكل", "swipe ↓ to remove" to "اسحب للأسفل للإزالة",
    "Type a title in English or Japanese romaji, at least two letters." to "أدخل عنواناً بالإنجليزية أو الروماجي، حرفين على الأقل."
)
