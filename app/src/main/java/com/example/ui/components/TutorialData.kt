package com.example.ui.components

import androidx.compose.ui.graphics.Color

enum class TutorialLangMode(val label: String) {
    BOTH("EN + العربية"),
    ENGLISH("English"),
    ARABIC("العربية")
}

enum class TutorialCategory(
    val id: String,
    val enTitle: String,
    val arTitle: String
) {
    ALL("all", "All", "الكل"),
    SETUP("setup", "Setup & Keys", "الإعداد والمفاتيح"),
    CASES("cases", "Cases & Speed", "الأنماط والسرعة"),
    WATCHERS("watchers", "Watchers & OCR", "المراقبة و OCR"),
    BUBBLE("bubble", "Main Bubble", "الفقاعة الرئيسية"),
    PRIORITY("priority", "Order & Fill All", "الأولوية والتوزيع"),
    TEAMCODE("teamcode", "teamcode", "نظام teamcode"),
    BROWSERS("browsers", "Browsers", "المتصفحات العائمة"),
    SETTINGS("settings", "Settings & Admin", "الإعدادات والأدمن")
}

data class TutorialGuideEntry(
    val id: String,
    val category: TutorialCategory,
    val accentColor: Color,
    val badgeEn: String,
    val badgeAr: String,
    val titleEn: String,
    val titleAr: String,
    val stepsEn: List<String>,
    val stepsAr: List<String>,
    val adminOnly: Boolean = false
)

object TutorialCatalog {

    val entries: List<TutorialGuideEntry> = listOf(
        TutorialGuideEntry(
            id = "setup_permissions",
            category = TutorialCategory.SETUP,
            accentColor = Color(0xFF10B981),
            badgeEn = "Required First Step",
            badgeAr = "الخطوة الأولى المطلوبة",
            titleEn = "Permissions & Setup Guide",
            titleAr = "دليل الأذونات والإعداد الأولي",
            stepsEn = listOf(
                "Open the Setup Guide banner on the Cases tab (or go to Settings → Permissions) and grant all core permissions:",
                "1. Notification Access: Reads incoming WhatsApp, WhatsApp Business & Instagram code messages immediately.",
                "2. Accessibility Service: Reads visible codes on screen, captures Screen OCR, fills external browsers, and performs TeamCode taps.",
                "3. Display Over Other Apps: Shows floating bubbles, area selection boxes, and floating browser windows.",
                "4. Ignore Battery Optimization & Notifications: Prevents Android from slowing down background monitoring."
            ),
            stepsAr = listOf(
                "افتح زر الإعداد (Setup) في تبويب الأنماط أو اذهب إلى الإعدادات ← الصلاحيات وقم بتفعيل جميع الأذونات الأساسية:",
                "١. الوصول للإشعارات: لقراءة أكواد واتساب، واتساب للأعمال، وإنستغرام فور وصولها.",
                "٢. خدمة إمكانية الوصول: لقراءة الأكواد من الشاشة، تشغيل قارئ الصور OCR، الملء التلقائي، وتنفيذ نقرات teamcode.",
                "٣. الظهور فوق التطبيقات الأخرى: لإظهار الفقاعات العائمة، مربع تحديد المنطقة، والمتصفحات العائمة.",
                "٤. استثناء توفير البطارية وإشعارات التشغيل: لمنع النظام من إيقاف المراقبة في الخلفية."
            )
        ),
        TutorialGuideEntry(
            id = "setup_keys",
            category = TutorialCategory.SETUP,
            accentColor = Color(0xFF06B6D4),
            badgeEn = "Encrypted Access",
            badgeAr = "دخول مشفر",
            titleEn = "Access Keys & Sealed Vault",
            titleAr = "مفاتيح الدخول والخزنة المشفرة",
            stepsEn = listOf(
                "Enter your single-use timed or unlimited access key on the lock screen to unlock the app.",
                "All keys, settings, profiles, and coordinates are merged inside a single encrypted vault (.sys_core.bin) with zero plaintext files.",
                "When a timed key expires, monitoring stops automatically and prompts for a new key. You can manually lock anytime via Settings → Lock App."
            ),
            stepsAr = listOf(
                "أدخل مفتاح التفعيل المؤقت أو المفتوح (صالح للاستخدام مرة واحدة) في شاشة القفل لفتح التطبيق.",
                "يتم دمج وتشفير جميع المفاتيح والإعدادات والحسابات والإحداثيات في ملف خزنة واحد مشفر بدون أي ملفات نصية مكشوفة.",
                "عند انتهاء مدة المفتاح يتوقف التطبيق تلقائياً ويطلب مفتاحاً جديداً، ويمكنك قفل التطبيق يدوياً في أي وقت من الإعدادات."
            )
        ),
        TutorialGuideEntry(
            id = "cases_modes",
            category = TutorialCategory.CASES,
            accentColor = Color(0xFF8B5CF6),
            badgeEn = "Cases Tab",
            badgeAr = "تبويب الأنماط",
            titleEn = "Shop2Game, Garena FF & Both Modes",
            titleAr = "أنماط الشحن: Shop2Game و Garena FF و Both",
            stepsEn = listOf(
                "Shop2Game (15–16 Digits): Extracts 15–16 digit numeric codes, cleans symbols, letters, emojis and list numbers (1. / 5-), merges split lines, and fills shop2game.com.",
                "Garena FF (12-Char): Extracts 12-character uppercase codes (A–Z and 0–9) and automatically splits/fills the 3 boxes or single box on reward.ff.garena.com.",
                "Both (Dual Mode): Watches for both code types simultaneously—routes 15–16 digit codes to open Shop2Game windows and 12-char codes to open Reward.FF windows."
            ),
            stepsAr = listOf(
                "Shop2Game (١٥–١٦ رقم): يلتقط الأكواد الرقمية، ينظفها تلقائياً من الرموز والحروف والإيموجي وترقيم القوائم، ويدمج الأسطر المقسمة لشحنها في shop2game.com.",
                "Garena FF (١٢ خانة): يلتقط أكواد الحروف الكبيرة والأرقام (12 حرف ورقم) ويملأ الخانات الثلاث أو الخانة الواحدة في reward.ff.garena.com.",
                "Both (الوضع المزدوج): يراقب النوعين معاً؛ يرسل الأكواد الرقمية لصفحات Shop2Game وأكواد الـ 12 خانة لصفحات Reward.FF تلقائياً."
            )
        ),
        TutorialGuideEntry(
            id = "cases_speed",
            category = TutorialCategory.CASES,
            accentColor = Color(0xFFF59E0B),
            badgeEn = "Speed Presets",
            badgeAr = "خيارات السرعة",
            titleEn = "Processing Speed: Normal, Fast, Ultra Fast",
            titleAr = "سرعة المعالجة: Normal و Fast و Ultra Fast",
            stepsEn = listOf(
                "Normal: Balanced safe timing for slower internet or heavy pages (standard OCR interval and gentler JS Confirm retries).",
                "Fast (Recommended): Crisp everyday speed with quick OCR polling and fast Confirm clicks.",
                "Ultra Fast: Zero-delay initial JS Confirm click, minimal accessibility cooldown, and fastest OCR & wave dispatch."
            ),
            stepsAr = listOf(
                "Normal (عادي): توقيت متوازن ومريح للإنترنت البطيء أو الصفحات الثقيلة.",
                "Fast (سريع - موصى به): سرعة ممتازة للاستخدام اليومي مع استجابة سريعة للـ OCR والضغط على تأكيد.",
                "Ultra Fast (فائق السرعة): ضغط فوري بدون تأخير على زر التأكيد في الصفحات، وأسرع فحص OCR وتوزيع دفعات."
            )
        ),
        TutorialGuideEntry(
            id = "priority_and_fill_all",
            category = TutorialCategory.PRIORITY,
            accentColor = Color(0xFF0EA5E9),
            badgeEn = "Smart Routing",
            badgeAr = "التوزيع والأولوية",
            titleEn = "Code Priority Order & Fill All (No Repeat)",
            titleAr = "ترتيب أولوية الأكواد ووضع الكل بدون تكرار",
            stepsEn = listOf(
                "1 Per Page: Processes at most 1 code per open floating browser window in one round (3 pages = top 3 codes). Single incoming codes rotate across pages.",
                "Fill All (No Repeat): Distributes EVERY unique new code across all open floating pages in fast waves until all are used, and never repeats a previously processed code. Tap the counter + Reset chip to clear history.",
                "Code Priority Order: Enter numbers like 3, 1, 2 and tap Save Priority. Page 1 gets Code #3 first, Page 2 gets Code #1, Page 3 gets Code #2 (or use Natural / Reverse presets)."
            ),
            stepsAr = listOf(
                "1 Per Page (كود واحد لكل صفحة): يعالج كوداً واحداً فقط في كل متصفح عائم مفتوح في المرة الواحدة، وإذا وصل كود منفرد ينتقل بالتناوب للصفحة التالية.",
                "Fill All No Repeat (الكل بدون تكرار): يوزع جميع الأكواد الجديدة على كل الصفحات المفتوحة على شكل دفعات سريعة دون تكرار أي كود تم تشغيله مسبقاً (يمكنك مسح السجل بالضغط على Reset).",
                "أولوية الأكواد (Code Priority): اكتب الترتيب مثل 3, 1, 2 واضغط Save Priority؛ ستأخذ الصفحة الأولى الكود رقم ٣، والثانية رقم ١، والثالثة رقم ٢."
            )
        ),
        TutorialGuideEntry(
            id = "watchers_ocr_roi",
            category = TutorialCategory.WATCHERS,
            accentColor = Color(0xFF14B8A6),
            badgeEn = "Anti-Spam OCR",
            badgeAr = "قراءة الشاشة بدون تكرار",
            titleEn = "App Watchers, Continuous OCR & Watch Area",
            titleAr = "مراقبة التطبيقات و OCR المستمر وتحديد المنطقة",
            stepsEn = listOf(
                "WhatsApp & Instagram Switches: Enable either or both apps. Existing messages already on screen are ignored when you start—only newly arriving codes trigger.",
                "Continuous OCR Watcher: Scans the screen visually for image/unselectable codes. When activated, it silently locks existing codes on screen and ONLY processes codes that appear AFTER activation—never repeating old codes.",
                "Select Watch Area (ROI): Draw a rectangle over the exact chat area you want to watch, and choose OCR or Text mode. All watchers will focus strictly inside your selected box and ignore UI labels or floating overlays."
            ),
            stepsAr = listOf(
                "مراقبة واتساب وإنستغرام: فعّل التطبيقات المطلوبة؛ يتجاهل التطبيق الأكواد القديمة الموجودة وقت التشغيل ويلتقط الأكواد الجديدة فقط.",
                "مراقب OCR المستمر: يقرأ الأكواد من الصور أو النصوص غير القابلة للنسخ. عند تشغيله يحفظ ما هو ظاهر حالياً بصمت ولا ينفذ إلا الأكواد الجديدة التي تظهر بعد التفعيل بدون تكرار أو إزعاج.",
                "تحديد منطقة المراقبة (Watch Area): ارسم مربعاً على منطقة الرسائل واختر نوع المراقبة (OCR أو نص) لحصر الفحص داخل هذا المربع وتجاهل باقي الشاشة والفقاعات."
            )
        ),
        TutorialGuideEntry(
            id = "main_bubble_gestures",
            category = TutorialCategory.BUBBLE,
            accentColor = Color(0xFF38BDF8),
            badgeEn = "Floating Control",
            badgeAr = "تحكم الفقاعة",
            titleEn = "Main Floating Bubble Gestures",
            titleAr = "إيماءات الفقاعة العائمة الرئيسية",
            stepsEn = listOf(
                "• 1-Tap (Single Click): Toggle Waiting Active / Paused. Flashes ✓ when a code is copied or confirmed.",
                "• 2-Tap (Double Click): Instant Screen OCR—immediately scans the screen (or selected area) once and processes visible codes right now.",
                "• 3-Tap (Triple Click): Toggle Continuous OCR Watcher ON/OFF to wait only for new codes.",
                "• Long Press: Open the Watch Area (ROI) box selector anywhere on screen to adjust area or switch between OCR and Text watcher.",
                "• Drag: Move the bubble to any screen edge."
            ),
            stepsAr = listOf(
                "• ضغطة واحدة: تشغيل أو إيقاف مؤقت للمراقبة (تومض علامة ✓ عند نسخ أو تأكيد الكود).",
                "• ضغطتان (Double Tap): مسح OCR فوري للشاشة أو المنطقة المحددة والتقاط الأكواد الظاهرة الآن فوراً.",
                "• ثلاث ضغطات (Triple Tap): تشغيل أو إيقاف مراقب OCR المستمر الذي ينتظر الأكواد الجديدة فقط.",
                "• ضغطة مطولة: فتح أداة تحديد منطقة المراقبة مباشرة فوق أي تطبيق.",
                "• السحب: حرك الفقاعة وثبتها على أي جانب من الشاشة."
            )
        ),
        TutorialGuideEntry(
            id = "teamcode_system",
            category = TutorialCategory.TEAMCODE,
            accentColor = Color(0xFFA855F7),
            badgeEn = "7-Digit Auto Clicker",
            badgeAr = "كود التيم والنقر التلقائي",
            titleEn = "teamcode: Independent 7-Digit Watcher & Clicker",
            titleAr = "نظام teamcode المستقل (٧ أرقام + نقر تلقائي)",
            stepsEn = listOf(
                "Completely separate from Shop2Game & Garena. Turn ON teamcode in the teamcode tab to launch its dedicated purple 'TC' floating bubble.",
                "1. Pick Click #1 & Click #2: Double-tap the TC bubble once to tap and save Click #1 on screen, then double-tap again to pick Click #2 (or type X/Y in the tab).",
                "2. Copy → Click #1 Delay: Choose how long to wait right after copying the 7-digit code before Click #1 runs: 0ms, 10ms, 50ms, 100ms, or 500ms.",
                "3. Click #1 → #2 Delay: Choose 0ms, 10ms, 20ms (ultra-fast atomic dual tap) up to 500ms, and verify placement with 'Test Saved Taps Now'.",
                "4. Middle Dots Auto-Clean: Automatically strips dots inside 7-digit codes (such as up to 8 middle dots like 123........4567 → 1234567).",
                "5. TC Bubble Gestures: 1-Tap = Wait for 7-digit text code • 2-Tap = Pick Coord #1 / #2 • 3-Tap = Select TeamCode Watch Area • Long Press = Continuous TeamCode OCR Watcher."
            ),
            stepsAr = listOf(
                "نظام مستقل تماماً عن شحن Shop2Game و Garena. فعّل المفتاح في تبويب teamcode لإظهار زر 'TC' العائم البنفسجي.",
                "١. حفظ إحداثيات النقرتين: اضغط ضغطتين على فقاعة TC لتحديد مكان النقرة الأولى على الشاشة، ثم ضغطتين مرة أخرى لحفظ النقرة الثانية (أو أدخل X/Y يدوياً).",
                "٢. تأخير النسخ ← النقرة ١: اختر مدة الانتظار بعد نسخ كود الـ 7 أرقام مباشرة وقبل تنفيذ النقرة الأولى: 0ms أو 10ms أو 50ms أو 100ms أو 500ms.",
                "٣. تأخير النقرة ١ ← ٢: اختر التأخير بين النقرة الأولى والثانية من 0ms أو 10ms أو 20ms (ضغط مزدوج فوري) حتى 500ms، وجربه بزر الاختبار.",
                "٤. تنظيف النقاط تلقائياً: يزيل النقاط داخل كود الـ 7 أرقام (مثل 8 نقاط في المنتصف 123........4567 ← 1234567) ثم ينقر الإحداثيات فوراً.",
                "٥. تحكم فقاعة TC: ضغطة واحدة = انتظار الكود النصي • ضغطتان = تحديد النقرة ١ ثم ٢ • ٣ ضغطات = تحديد منطقة المراقبة • ضغطة مطولة = مراقب OCR لـ teamcode."
            )
        ),
        TutorialGuideEntry(
            id = "browsers_multiprofile",
            category = TutorialCategory.BROWSERS,
            accentColor = Color(0xFF0284C7),
            badgeEn = "Up to 8 Profiles",
            badgeAr = "حتى ٨ حسابات",
            titleEn = "Multi-Profile Floating Browsers & Auto-Confirm",
            titleAr = "المتصفحات العائمة متعددة الحسابات والتأكيد التلقائي",
            stepsEn = listOf(
                "Create up to 8 Isolated Profiles in the Browsers tab (each keeps separate cookies and logged-in accounts).",
                "Tap 'Float s2g' or 'Float reward.ff' on any profile to open multiple floating windows at the same time.",
                "Window Controls: Drag the top bar to move, drag the bottom-right corner (◢) to resize, tap '−' to minimize to a tiny numbered edge bubble (e.g. P1•1), or tap 'Fill' to paste your clipboard code manually.",
                "Keep 'Auto-paste & confirm on redeem pages' ON so captured codes fill inputs and trigger Confirm across all matching open profiles."
            ),
            stepsAr = listOf(
                "أنشئ حتى ٨ بروفايلات معزولة في تبويب Browsers (كل بروفايل يحتفظ بتسجيل دخوله وبياناته الخاصة بشكل مستقل).",
                "اضغط 'Float s2g' أو 'Float reward.ff' لفتح عدة نوافذ عائمة لحسابات مختلفة في نفس الوقت.",
                "التحكم بالنافذة: اسحب الشريط العلوي للتحريك، اسحب الزاوية السفلية اليمنى (◢) لتغيير الحجم، اضغط '−' لتصغيرها إلى فقاعة مرقمة على الحافة، أو اضغط 'Fill' للصق الكود يدوياً.",
                "تأكد من تفعيل 'Auto-paste & confirm' ليتم لصق الأكواد والضغط على تأكيد تلقائياً في جميع النوافذ المفتوحة."
            )
        ),
        TutorialGuideEntry(
            id = "settings_and_admin",
            category = TutorialCategory.SETTINGS,
            accentColor = Color(0xFF64748B),
            badgeEn = "Preferences & Security",
            badgeAr = "الإعدادات والأمان",
            titleEn = "Settings, Copy Alerts & Admin Control",
            titleAr = "الإعدادات وتنبيهات النسخ ولوحة الأدمن",
            stepsEn = listOf(
                "Copy Feedback: Toggle Vibration and Sound notification when a new code is captured.",
                "Auto-start after reboot: Automatically resumes monitoring services when your phone restarts.",
                "Lock App: Locks your session back to the Access Key gate.",
                "Admin Panel (Admin Key only): Generate timed (15 Min to 30 Days / Custom) or Unlimited single-use keys, Destroy revoked keys inside the vault, or Wipe Encrypted Vault & Exit."
            ),
            stepsAr = listOf(
                "تنبيهات النسخ: تفعيل أو إيقاف الاهتزاز والصوت عند التقاط أي كود جديد.",
                "التشغيل التلقائي بعد إعادة التشغيل: يعيد تشغيل خدمة المراقبة تلقائياً عند إعادة تشغيل الهاتف.",
                "قفل التطبيق (Lock App): يعيدك فوراً لشاشة إدخال مفتاح الدخول.",
                "لوحة الأدمن (لمفتاح الأدمن فقط): إنشاء مفاتيح مؤقتة أو مفتوحة صالحة لمرة واحدة، تدمير المفاتيح، أو مسح الخزنة المشفرة بالكامل."
            )
        )
    )
}
