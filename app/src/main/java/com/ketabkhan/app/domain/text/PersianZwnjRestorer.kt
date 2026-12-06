package com.ketabkhan.app.domain.text

/**
 * Pure Kotlin morphological ZWNJ (نیم‌فاصله) restorer for Persian text extracted from PDFs.
 * Free of Android framework dependencies for fast JVM unit testing.
 */
object PersianZwnjRestorer {

  private const val ZWNJ = '\u200C'

  private val protectedNonSplitWords = setOf(
    // میز و هم‌خانواده‌ها
    "میز", "میزها", "میزهای", "میزهایی", "میزگرد", "میزتحریر", "میزان", "میزبان", "میزبانی",
    // میدان و هم‌خانواده‌ها
    "میدان", "میدانی", "میدانها", "میدانهای", "میدانچه",
    // میان و هم‌خانواده‌ها
    "میان", "میانی", "میانه", "میانه‌رو", "میانجی", "میانگین", "میانبر",
    // میوه و هم‌خانواده‌ها
    "میوه", "میوهها", "میوههای", "میوههایی", "میوه‌فروش", "میوه‌جات",
    // میل و هم‌خانواده‌ها (از جمله میلانی تا هرگز می+لانی نشود)
    "میل", "میلی", "میلاد", "میلادی", "میلان", "میلانی", "میلیون", "میلیارد", "میلیمتری", "میلیمتر", "میلیگرم",
    // میهن و هم‌خانواده‌ها
    "میهن", "میهنی", "میهنم", "میهندوست", "میهن‌پرست",
    // میخ، مینا و دیگر واژگان می-آغاز
    "میخ", "میخی", "میخک", "میخچه", "مینا", "مینایی", "میناکاری",
    "میعاد", "میکده", "میخانه", "میراث", "میش", "میترا", "مینو", "مینوی",
    "میهمان", "میهمانی", "میگسار", "میخواره", "میکروب", "میکروسکوپ", "میگرن", "میگو", "میسر", "میمون",
    // نمک، نماز، نمونه، نمودار، نمایش و هم‌خانواده‌ها
    "نمک", "نمکی", "نمکدان", "نمکزار", "نمکین",
    "نماز", "نمازی", "نمازگزار", "نمازخانه",
    "نمونه", "نمونهها", "نمونههای", "نمونههایی",
    "نمودار", "نمودارها", "نمودارهای",
    "نمایش", "نمایشی", "نمایشگاه", "نمایشنامه", "نمایان",
    "نمد", "نمدی", "نماد", "نمادین", "نمره", "نمناک", "نمود", "نمودن",
    // بهار، گواه، شاه، صدا، جدا، خدا، شما، آنها، اینها
    "تنها", "تنهایی", "تنهای", "انتها", "انتهایی", "انتهای",
    "اشتها", "اشتهایی", "اشتهای", "منتها", "منتهای",
    "بها", "بهای", "بهایی", "رها", "رهایی", "رهای",
    "گواه", "گواهی", "گواهان", "شاه", "شاهان", "شاهنشاه", "شاهین",
    "بهار", "بهاری", "بهمن", "بهبود", "بهبودی", "بهتر", "بهترین",
    "بهشت", "بهشتی", "بهداشت", "بهداشتی", "بهروز", "بهزاد", "بهرام", "بهره",
    "صدا", "صدای", "صدایی", "جدا", "جدای", "جدایی", "خدا", "خدای", "خدایی",
    "شما", "شمایی", "آنها", "اینها", "آنهای", "اینهای", "آنهایی", "اینهایی",
    // واژگان غیرتفکیک‌پذیر دیگر
    "نوش", "نوشابه", "نوشیدنی", "نوروز", "نوجوان", "نوزاد", "نوآوری",
    "لآلی", "مآل", "مآب", "مآخذ",
  )

  private val gluedNonPluralHaExceptions = setOf(
    "تنها", "تنهایی", "تنهای",
    "انتها", "انتهایی", "انتهای",
    "اشتها", "اشتهایی", "اشتهای",
    "منتها", "منتهای",
    "اژدها", "اژدهای", "اژدهایی",
    "فقها", "سفها",
    "بها", "بهایی", "بهای", "بهایم",
    "رها", "رهایی", "رهای",
    "صدها", "دهها",
    "آنها", "اینها", "آنهای", "اینهای", "آنهایی", "اینهایی",
    "شماها",
  )

  private val knownTwoLetterPluralNouns = setOf(
    "شب", "گل", "زن", "دل", "سر", "پا", "جا", "مو", "لب", "کف", "در", "پر", "تب", "غم", "لب",
  )

  private val nonPluralStemsBeforeHa = setOf(
    "تن", "انت", "اشت", "منت", "اژد", "فق", "سف", "آن", "این", "شما",
  )

  private val knownGluedPluralHaStems = setOf(
    "یادداشت", "کتاب", "درخت", "کلمه", "مطلب", "بخش", "فصل", "سند",
    "مثال", "گزارش", "پژوهش", "آزمایش", "داستان", "شعر", "بیت", "موضوع",
    "تغییر", "تحقیق", "تصویر", "ساختار", "بلوک", "دستور", "پاسخ", "پرسش",
    "فهرست", "عنوان", "مورد", "حالت", "روش", "نمودار", "میدان", "میز",
    "دفتر", "سخن", "حرف", "کار", "روز", "شب", "شهر", "قلم", "واژه",
    "زمین", "نام", "سال", "ماه", "دست", "سیستم", "کشور", "ماشین",
  )

  private val knownSilentHeIndefiniteStems = setOf(
    "خانه", "صفحه", "جمله", "کلمه", "برنامه", "مقاله", "مسئله", "مساله",
    "دوره", "هفته", "مرحله", "تجربه", "رابطه", "پدیده", "مجموعه", "سامانه",
    "رسانه", "جامعه", "منطقه", "شبکه", "گوشه", "لبه", "پرده", "قطعه",
    "تکه", "نسخه", "وظیفه", "شماره", "گزینه", "نکته", "حوزه", "عرصه",
    "گونه", "پروژه", "سازه", "جاده", "قاره", "ستاره", "کوچه", "بچه",
    "ساده", "تازه", "زنده", "بسته", "خسته", "هسته", "نوشته", "گفته",
    "دیده", "شنیده", "خوانده", "رفته", "آمده", "مانده", "شده", "کرده",
    "ساخته", "یافته", "افزوده", "فرستاده", "آورده", "گرفته", "داده", "نهاده",
    "گذاشته", "نشسته", "افتاده", "ایستاده", "کتابخانه", "روزنامه", "شناسنامه",
    "آشیانه", "کارخانه", "چاپخانه", "پژوهشکده", "دانشکده", "داروخانه",
    "اندازه", "سابقه", "لاحقه", "فاصله", "حاشیه", "زاویه", "پایه", "مایه",
    "سایه", "لایه", "درجه", "لحظه", "نقطه", "عرشه", "قله", "ریشه", "شاخه",
    "تپه", "دره", "چشمه", "پنجره", "تخته", "حلقه", "سکه", "برگه", "ورقه",
    "شیشه", "کیسه", "جعبه", "کاسه", "پله", "لهجه", "بهانه", "ترانه", "افسانه",
    "نشانه", "زبانه", "دهانه", "رایانه", "نشریه", "نظریه", "فرضیه", "قضیه",
    "هدیه", "توصیه", "جریمه", "غریزه", "انگیزه", "عقیده", "اندیشه", "پیشینه",
    "ماده", "ایده", "قاعده", "آینده", "گذشته", "پرنده", "خواننده", "نویسنده",
    "نماینده", "گوینده", "سازنده", "گیرنده", "دهنده", "بیننده", "دارنده",
    "نادانسته", "دانسته", "شایسته", "وابسته", "پیوسته",
  )

  private val protectedYaiEzafeWords = setOf(
    "دریای", "دنیای", "رویای", "رؤیای", "احیای", "آسیای", "کیمیای",
    "جغرافیای", "گویای", "پویای", "جویای", "اشیای", "اولیای", "انبیای",
    "اصفیای", "اشقیای", "سوفیای", "مافیای", "مدیای", "مومیای", "سوریای",
    "ایتالیای", "اسپانیای", "آلمانیای", "بریتانیای", "استرالیای", "کلمبیای",
    "اتوپیای", "یوتوپیای", "فوبیای", "بیای", "نیای", "پریای", "ثریای", "علیای", "محیای",
    "مزایای", "هدایای", "قضایای", "بقایای", "زوایای", "بلایای", "نوایای", "سجایای",
  )

  private val knownSilentHePastParticiples = setOf(
    "نوشته", "خوانده", "دیده", "گفته", "شنیده", "رفته", "آمده", "مانده",
    "شده", "کرده", "گرفته", "داده", "آورده", "برده", "خورده", "گذاشته",
    "نشسته", "ساخته", "یافته", "توانسته", "دانسته", "خواسته", "پنداشته",
    "گشته", "ایستاده", "افتاده", "فرستاده", "نهاده", "افزوده", "پوشیده",
  )

  private val nonVerbWordsAfterMi = setOf(
    "و", "از", "به", "در", "با", "را", "که", "تا", "یا", "اما", "ولی",
    "اگر", "هم", "نیز", "این", "آن", "یک", "دو", "سه", "چهار", "پنج",
    "بسیار", "خیلی", "سرخ", "ناب", "کهنه", "سفید", "شیراز", "انگور",
    "میدان", "میز", "میل", "میهن",
  )

  private val functionWordsNoSuffix = setOf(
    "از", "به", "در", "که", "با", "تا", "یا", "و", "را", "اگر", "اما",
    "ولی", "چون", "زیرا", "هم", "نیز", "پس", "برای", "بر", "بی",
  )

  private val commonVerbBasesForGluedSplit = listOf(
    // Past / present high-frequency stems
    "شود", "شد", "شوند", "شدند", "شوم", "شدم", "شوی", "شدی", "شویم", "شدیم", "شوید", "شدید",
    "کند", "کرد", "کنند", "کردند", "کنم", "کردم", "کنی", "کردی", "کنیم", "کردیم", "کنید", "کردید",
    "گوید", "گفت", "گویند", "گفتند", "گویم", "گفتم", "گویی", "گفتی", "گوییم", "گفتیم", "گویید", "گفتید",
    "خواهد", "خواست", "خواهند", "خواستند", "خواهم", "خواستم", "خواهی", "خواستی", "خواهیم", "خواستیم", "خواهید", "خواستید",
    "تواند", "توانست", "توانند", "توانستند", "توانم", "توانستم", "توانی", "توانستی", "توانیم", "توانستیم", "توانید", "توانستید", "توان",
    "داند", "دانست", "دانند", "دانستند", "دانم", "دانستم", "دانی", "دانستی", "دانیم", "دانستیم", "دانید", "دانستید",
    "آید", "آمد", "آیند", "آمدند", "آیم", "آمدم", "آیی", "آمدی", "آییم", "آمدیم", "آیید", "آمدید",
    "رود", "رفت", "روند", "رفتند", "روم", "رفتم", "روی", "رفتی", "رویم", "رفتیم", "روید", "رفتید",
    "زد", "زند", "زنند", "زدند", "زنم", "زدم", "زنی", "زدی", "زنیم", "زدیم", "زنید", "زدید",
    "بیند", "دید", "بینند", "دیدند", "بینم", "دیدم", "بینی", "دیدی", "بینیم", "دیدیم", "بینید", "دیدید",
    "دهد", "داد", "دهند", "دادند", "دهم", "دادم", "دهی", "دادی", "دهیم", "دادیم", "دهید", "دادید",
    "گیرد", "گرفت", "گیرند", "گرفتند", "گیرم", "گرفتم", "گیری", "گرفتی", "گیریم", "گرفتیم", "گیرید", "گرفتید",
    "خورد", "خورند", "خوردند", "خورم", "خوردم", "خوری", "خوردی", "خوریم", "خوردیم", "خورید", "خوردید",
    "ماند", "مانند", "ماندند", "مانم", "ماندم", "مانی", "ماندی", "مانیم", "ماندیم", "مانید", "ماندید",
    "دارد", "داشت", "دارند", "داشتند", "دارم", "داشتم", "داری", "داشتی", "داریم", "داشتیم", "دارید", "داشتید",
    "باشد", "باشند", "باشم", "باشی", "باشیم", "باشید",
    "نویسد", "نوشت", "نویسم", "نویسی", "نویسیم", "نویسید", "نویسند", "نوشتم", "نوشتی", "نوشتیم", "نوشتید", "نوشتند",
    "خواند", "خوانم", "خوانی", "خوانیم", "خوانید", "خوانند", "خواندم", "خواندی", "خواندند",
    "برد", "برند", "بردند", "آورد", "آورم", "آوری", "آوریم", "آورید", "آورند", "آوردند",
    "فهمد", "فهمم", "فهمی", "فهمید", "پرسد", "پرسم", "پرسی", "پرسید", "شناسد", "شناسم", "شناسی", "شناخت",
    "گذارد", "گذارم", "گذاری", "گذاریم", "گذارید", "گذاشت", "نشیند", "نشینم", "نشینی", "نشست",
    "فروشد", "فروخت", "خرد", "خرید", "سازد", "سازم", "سازی", "سازیم", "ساخت", "افتد", "افتیم", "افتند", "افتاد", "ایستد", "ایستاد",
    "پندارد", "پنداشت", "شمارد", "شماریم", "شمرد", "پذیرد", "پذیرم", "پذیری", "پذیرفت",
    "ریزد", "ریزیم", "ریخت", "سوزد", "سوخت", "کشد", "کشم", "کشی", "کشیم", "کشید", "بندد", "بندم", "بندی", "بست",
    "خندد", "خندید", "گرید", "گریست", "ترسد", "ترسید", "گذرد", "گذرم", "گذری", "گذشت",
    "یافت", "یابد", "یابم", "یابی", "یابیم", "یابید", "یابند", "آفریند", "آفرید", "چرخد", "چرخی", "چرخید", "پوشد", "پوشم", "پوشی", "پوشید",
    "گردد", "گردم", "گردی", "گردیم", "گردید", "گردند", "گشت", "گشتند",
    "رسد", "رسم", "رسی", "رسیم", "رسید", "رسند", "رسیدند", "خیزد", "خاست", "اندازد", "انداخت",
  ).toSet()

  private val compoundFirstAlifMaddaPrefixes = setOf(
    "نوش", "خوش", "دل", "هم", "کم", "پر", "پاک", "کار", "دست", "رنگ",
    "مهر", "جهان", "گل", "سر", "تن", "خود", "روان", "زود", "دیر", "پسا",
  )

  private val alifMaddaSecondParts = setOf(
    "آفرین", "آفرینی", "آلود", "آلوده", "آمیز", "آور", "آوری", "آمد", "آمدن",
    "آمدید", "آرام", "آرا", "آرایی", "آشنا", "آشنایی", "آموز", "آموزی",
    "آهنگ", "آباد", "آبادی", "آزما", "آزمایی", "آورد", "آورده",
  )

  private val knownBeynSecondParts = setOf(
    "رشته‌ای", "رشتهای", "شهری", "فردی", "فرهنگی", "گروهی", "متنی", "نسلی",
    "دولتی", "بانکی", "دانشگاهی", "قاره‌ای", "قارهای", "سیاره‌ای", "سیارهای",
    "کهکشانی", "واژه‌ای", "واژهای", "سطری", "مللی",
  )

  private val knownBeCompoundSecondParts = setOf(
    "استثنای", "استثنا", "ویژه", "علاوه", "خصوص", "طور", "منظور", "تدریج",
    "سادگی", "سرعت", "راحتی", "خوبی", "شدت", "تازگی", "ناچار",
    "مراتب", "ندرت", "وفور", "سختی", "آسانی", "درستی", "موقع", "تندی", "احتمال",
  )

  private val compoundVavPairs: Map<String, Pair<String, String>> = listOf(
    "گفت" to "گو",
    "رفت" to "آمد",
    "جست" to "جو",
    "شست" to "شو",
    "پخت" to "پز",
    "خرید" to "فروش",
    "زد" to "بند",
    "زد" to "خورد",
    "کم" to "بیش",
    "زیر" to "رو",
    "کم" to "زیاد",
    "سرد" to "گرم",
    "تلخ" to "شیرین",
    "شب" to "روز",
    "تک" to "توک",
    "بگو" to "مگو",
    "برو" to "بیا",
    "دار" to "ندار",
    "سوز" to "گداز",
    "تاب" to "توان",
    "جمع" to "جور",
    "ریز" to "درشت",
    "چپ" to "راست",
    "بالا" to "پایین",
    "دور" to "بر",
    "پشت" to "رو",
  ).associate { (left, right) -> "${left}و$right" to (left to right) }

  private val consonantHeNonSilentEndings = listOf("اه", "وه")
  private val consonantHeExceptions = setOf("توجیه", "شبیه", "وجیه", "فقیه", "نزیه", "مکروه", "انبوه")

  // 1. Broken inside می / نمی prefix due to PDFBox spacing: "م یزد" -> "می‌زد", "نم یزد" -> "نمی‌زد"
  private val brokenMiRegex = Regex(
    "(?<![\\u0621-\\u06D5\\p{Nd}])م\\s+ی([\\u0621-\\u06D5]{2,})(?![\\u0621-\\u06D5])"
  )
  private val brokenNemiRegex = Regex(
    "(?<![\\u0621-\\u06D5\\p{Nd}])نم\\s+ی([\\u0621-\\u06D5]{2,})(?![\\u0621-\\u06D5])"
  )

  // 2. Shifted single-consonant before Alif Madda (e.g., "نو شآفرین" -> "نوش‌آفرین")
  private val shiftedConsonantBeforeAlifMaddaRegex = Regex(
    "([\\u0621-\\u06D5]{2,})\\s+([بپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی])(آ[\\u0621-\\u06D5]{2,})"
  )

  // Compound noun/adj with space before آ... (e.g., "نوش آفرین" -> "نوش‌آفرین")
  private val spacedAlifMaddaCompoundRegex = Regex(
    "([\\u0621-\\u06D5]{2,})\\s+(آ[\\u0621-\\u06D5]{2,})"
  )

  // 3. Compound verb prefixes with spaces: "بر می گردد" / "در می آید" -> "برمی‌گردد" / "درمی‌آید"
  private val compoundMiRegex = Regex(
    "(?<![\\u0621-\\u06D5])(بر|در|فرا|باز|ور)\\s+(ن)?می\\s+([\\u0621-\\u06D5]{2,})"
  )

  // Standalone "می <verb>" or "نمی <verb>"
  private val spacedMiVerbRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])(ن?می)\\s+([\\u0621-\\u06D5]{2,})"
  )

  // Glued "می<verb>" / "نمی<verb>" when missing ZWNJ
  private val gluedMiVerbRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])(ن?می)([\\u0621-\\u06D5]{2,})(?![\\u0621-\\u06D5])"
  )

  // 4. Prefix بین + ال... or known compound second parts
  private val spacedBeynAlRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])بین\\s+(ال[\\u0621-\\u06D5]{2,})"
  )
  private val gluedBeynAlRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])بین(ال[\\u0621-\\u06D5]{2,})(?![\\u0621-\\u06D5])"
  )
  private val gluedBeynCompoundRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])بین([\\u0621-\\u06D5]{3,})(?![\\u0621-\\u06D5])"
  )

  // 5. Prefix به + known compound second parts (never touches standalone "به <noun>")
  private val gluedBeCompoundRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])به([\\u0621-\\u06D5]{3,})(?![\\u0621-\\u06D5])"
  )

  // 6. Plural & superlative suffixes separated by space
  private val spacedSuffixRegex = Regex(
    "([\\u0621-\\u06D5]{2,})\\s+(هایشان|هایتان|هایمان|هایی|هایش|هایت|هایم|های|ها|ترین)(?![\\u0621-\\u06D5])"
  )

  // Comparative "تر" after silent ه
  private val spacedTarSuffixRegex = Regex(
    "([\\u0621-\\u06D5]{2,}ه)\\s+(تر)(?![\\u0621-\\u06D5])"
  )

  // Glued silent ه + ها/های/هایی without ZWNJ (e.g., "نادانستههای" -> "نادانسته\u200Cهای")
  private val gluedSilentHePluralRegex = Regex(
    "([\\u0621-\\u06D5]{2,}ه)(هایشان|هایتان|هایمان|هایی|هایش|هایت|هایم|های|ها)(?![\\u0621-\\u06D5])"
  )

  // Glued silent ه + اند/ام/ای/ایم/اید (e.g., "نوشتهاند" -> "نوشته\u200Cاند", "خانهای" -> "خانه\u200Cای")
  private val gluedSilentHeAndRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])([\\u0621-\\u06D5]{2,}ه)(اند)(?![\\u0621-\\u06D5])"
  )
  private val gluedSilentHeEncliticRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])([\\u0621-\\u06D5]{2,}ه)(ام|ای|ایم|اید)(?![\\u0621-\\u06D5])"
  )

  // Glued stem ending in ی + ای (e.g., "ایرانیای" -> "ایرانی\u200Cای")
  private val gluedYaiIndefiniteRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])([\\u0621-\\u06D5]{3,}ی)ای(?![\\u0621-\\u06D5])"
  )

  // Glued noun + ها/های/هایی (unified across ALL Persian nouns, e.g., "سیستمهای" -> "سیستم\u200Cهای")
  private val gluedSafeNounPluralRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])([\\u0621-\\u06D5]{2,})(هایشان|هایتان|هایمان|هایی|هایش|هایت|هایم|های|ها)(?![\\u0621-\\u06D5])"
  )

  // 7. Ezafe "ه ی" or "ه\u200Cی" -> "هٔ"
  private val silentHeEzafeRegex = Regex(
    "([\\u0621-\\u06D5]{2,}ه)(?:\\s+|\\u200C)ی(?![\\u0621-\\u06D5])"
  )

  // 8. Spaced enclitic pronouns / copula after silent ه (e.g., "رفته ام" -> "رفته‌ام", "خانه ای" -> "خانه‌ای")
  private val silentHeEncliticRegex = Regex(
    "([\\u0621-\\u06D5]{2,}ه)\\s+(ام|ای|اش|ات|ایم|اید|اند)(?![\\u0621-\\u06D5])"
  )

  private val persianTokenRegex = Regex(
    "(?<![\\u0621-\\u06D5\\u200C])[\\u0621-\\u06D5]+(?![\\u0621-\\u06D5\\u200C])"
  )

  fun restore(text: String): String {
    if (text.isBlank()) return text

    var result = text

    // Step 1: Fix split prefixes "م یزد" -> "می‌زد", "نم یزد" -> "نمی‌زد"
    result = brokenNemiRegex.replace(result) { match ->
      val stem = match.groupValues[1]
      if (isLikelyVerbTail(stem)) "نمی$ZWNJ$stem" else match.value
    }
    result = brokenMiRegex.replace(result) { match ->
      val stem = match.groupValues[1]
      if (isLikelyVerbTail(stem) || stem.length >= 2) "می$ZWNJ$stem" else match.value
    }

    // Step 2: Fix shifted consonant before Alif Madda ("نو شآفرین" -> "نوش‌آفرین")
    result = shiftedConsonantBeforeAlifMaddaRegex.replace(result) { match ->
      val left = match.groupValues[1]
      val detached = match.groupValues[2]
      val alifPart = match.groupValues[3]
      val secondWordCheck = "$detached$alifPart"
      if (secondWordCheck in protectedNonSplitWords || isKnownVerbBase(secondWordCheck)) {
        match.value
      } else {
        "$left$detached$ZWNJ$alifPart"
      }
    }

    result = spacedAlifMaddaCompoundRegex.replace(result) { match ->
      val left = match.groupValues[1]
      val right = match.groupValues[2]
      if (left in compoundFirstAlifMaddaPrefixes && right in alifMaddaSecondParts) {
        "$left$ZWNJ$right"
      } else {
        match.value
      }
    }

    // Step 3: Compound verb prefixes ("بر می گردد" -> "برمی‌گردد")
    result = compoundMiRegex.replace(result) { match ->
      val prefix = match.groupValues[1]
      val neg = match.groupValues[2]
      val stem = match.groupValues[3]
      if (stem !in nonVerbWordsAfterMi && isLikelyVerbTail(stem)) {
        "$prefix${neg}می$ZWNJ$stem"
      } else {
        match.value
      }
    }

    // Standalone spaced "می <verb>" / "نمی <verb>"
    result = spacedMiVerbRegex.replace(result) { match ->
      val prefix = match.groupValues[1]
      val wordAfter = match.groupValues[2]
      if (wordAfter !in nonVerbWordsAfterMi && isLikelyVerbTail(wordAfter)) {
        "$prefix$ZWNJ$wordAfter"
      } else {
        match.value
      }
    }

    // Glued "می<verb>" / "نمی<verb>" respecting exception dictionary
    result = gluedMiVerbRegex.replace(result) { match ->
      val fullWord = match.value
      val prefix = match.groupValues[1]
      val stem = match.groupValues[2]
      if (fullWord in protectedNonSplitWords || stem !in commonVerbBasesForGluedSplit) {
        fullWord
      } else {
        "$prefix$ZWNJ$stem"
      }
    }

    // Step 4: Decompose glued Persian letter-written numbers (e.g., "بیستونهروزه" -> "بیست‌ونه روزه")
    result = PersianNumberWordSplitter.splitInText(result)

    // Step 5: Exact glued compound dictionary + spaced compound normalisations + و-joined compounds
    result = PersianCompoundDictionary.restoreInText(result)
    val spacedCompounds = mapOf(
      "عقب مانده" to "عقب${ZWNJ}مانده",
      "عقب ماندگی" to "عقب${ZWNJ}ماندگی",
      "عقب افتادگی" to "عقب${ZWNJ}افتادگی",
      "دست کم" to "دست${ZWNJ}کم",
      "کم کم" to "کم${ZWNJ}کم",
      "یک باره" to "یک${ZWNJ}باره",
      "همه جا" to "همه${ZWNJ}جا",
      "همه کس" to "همه${ZWNJ}کس",
      "آب و هوا" to "آب${ZWNJ}وهوا",
      "دست اندرکاران" to "دست${ZWNJ}اندرکاران",
      "راه حل" to "راه${ZWNJ}حل",
    )
    for ((spaced, zwnjForm) in spacedCompounds) {
      result = result.replace(spaced, zwnjForm)
    }
    result = persianTokenRegex.replace(result) { match ->
      val tok = match.value
      val pair = compoundVavPairs[tok]
      if (pair != null) {
        "${pair.first}${ZWNJ}و${pair.second}"
      } else {
        tok
      }
    }

    // Step 6: Prefix بین + word ("بینالمللی" -> "بین‌المللی") & known به + compound ("بهاستثنای" -> "به‌استثنای")
    result = spacedBeynAlRegex.replace(result) { match ->
      "بین$ZWNJ${match.groupValues[1]}"
    }
    result = gluedBeynAlRegex.replace(result) { match ->
      "بین$ZWNJ${match.groupValues[1]}"
    }
    result = gluedBeynCompoundRegex.replace(result) { match ->
      val tail = match.groupValues[1]
      if (tail in knownBeynSecondParts) "بین$ZWNJ$tail" else match.value
    }
    result = gluedBeCompoundRegex.replace(result) { match ->
      val full = match.value
      val tail = match.groupValues[1]
      if (full !in protectedNonSplitWords && tail in knownBeCompoundSecondParts) {
        "به$ZWNJ$tail"
      } else {
        full
      }
    }

    // Step 7: Spaced suffixes ها، های، هایی، ترین، تر
    result = spacedSuffixRegex.replace(result) { match ->
      val base = match.groupValues[1]
      val suffix = match.groupValues[2]
      if (base in functionWordsNoSuffix) {
        match.value
      } else {
        "$base$ZWNJ$suffix"
      }
    }

    result = spacedTarSuffixRegex.replace(result) { match ->
      val base = match.groupValues[1]
      val suffix = match.groupValues[2]
      if (isSilentHeWord(base)) "$base$ZWNJ$suffix" else match.value
    }

    // Step 8: Glued silent-ه plural ("نادانستههای") & enclitic/indefinite ("نوشتهاند", "خانهای")
    result = gluedSilentHePluralRegex.replace(result) { match ->
      val base = match.groupValues[1]
      val suffix = match.groupValues[2]
      if (isSilentHeWord(base) && match.value !in gluedNonPluralHaExceptions) "$base$ZWNJ$suffix" else match.value
    }

    result = gluedSilentHeAndRegex.replace(result) { match ->
      val base = match.groupValues[1]
      val suffix = match.groupValues[2]
      if (isSilentHeWord(base)) "$base$ZWNJ$suffix" else match.value
    }

    result = gluedSilentHeEncliticRegex.replace(result) { match ->
      val fullWord = match.value
      val base = match.groupValues[1]
      val enclitic = match.groupValues[2]
      if (fullWord in gluedNonPluralHaExceptions || fullWord in protectedNonSplitWords) {
        fullWord
      } else if (enclitic == "ای" && isSilentHeIndefiniteCandidate(base)) {
        "$base$ZWNJ$enclitic"
      } else if (enclitic != "ای" && base in knownSilentHePastParticiples) {
        "$base$ZWNJ$enclitic"
      } else {
        fullWord
      }
    }

    // Step 9: Glued ی + ای indefinite ("ایرانیای" -> "ایرانی‌ای")
    result = gluedYaiIndefiniteRegex.replace(result) { match ->
      val fullWord = match.value
      val base = match.groupValues[1]
      if (base.endsWith("ای") || fullWord in protectedYaiEzafeWords || fullWord in protectedNonSplitWords) {
        fullWord
      } else {
        "$base${ZWNJ}ای"
      }
    }

    // Step 10: Unified glued noun plural ("سیستمهای" -> "سیستم‌های", "کتابها" -> "کتاب‌ها")
    result = gluedSafeNounPluralRegex.replace(result) { match ->
      val fullWord = match.value
      val base = match.groupValues[1]
      val suffix = match.groupValues[2]
      if (isSafeGluedPluralNoun(fullWord, base, suffix)) {
        "$base$ZWNJ$suffix"
      } else {
        fullWord
      }
    }

    // Step 11: Ezafe هٔ ("صفحه ی" -> "صفحهٔ") & spaced silent-ه enclitics ("رفته ام" -> "رفته‌ام")
    result = silentHeEzafeRegex.replace(result) { match ->
      val base = match.groupValues[1]
      if (isSilentHeWord(base)) "${base}ٔ" else match.value
    }

    result = silentHeEncliticRegex.replace(result) { match ->
      val base = match.groupValues[1]
      val enclitic = match.groupValues[2]
      if (isSilentHeWord(base)) "$base$ZWNJ$enclitic" else match.value
    }

    // Re-apply exact compound dictionary on newly isolated base tokens (e.g. "دانشگاه‌" inside "دانشگاه‌های")
    result = PersianCompoundDictionary.restoreInText(result)

    // Cleanup any accidental duplicate ZWNJ
    return result.replace(Regex("$ZWNJ{2,}"), "$ZWNJ")
  }

  private fun isSafeGluedPluralNoun(fullWord: String, base: String, suffix: String): Boolean {
    if (fullWord in gluedNonPluralHaExceptions || fullWord in protectedNonSplitWords) return false
    if (base in functionWordsNoSuffix || base in nonPluralStemsBeforeHa) return false
    if (base.endsWith('ه')) return false // handled exclusively by silent-ه rule above
    if (base in knownGluedPluralHaStems) return true
    if (base.length >= 3) return true
    return base in knownTwoLetterPluralNouns
  }

  private fun isSilentHeIndefiniteCandidate(base: String): Boolean {
    if (!isSilentHeWord(base)) return false
    if (base in knownSilentHeIndefiniteStems) {
      val stemWithoutHe = base.dropLast(1)
      // Avoid breaking genuine plural phrases like "زمین‌های" or "نام‌های" unless stem is not a frequent plural noun
      if (stemWithoutHe in knownGluedPluralHaStems) return false
      return true
    }
    return false
  }

  private fun isSilentHeWord(word: String): Boolean {
    if (word.length < 3 || word in functionWordsNoSuffix || word in consonantHeExceptions) {
      return false
    }
    if (!word.endsWith('ه')) return false
    return consonantHeNonSilentEndings.none { word.endsWith(it) }
  }

  private fun isKnownVerbBase(token: String): Boolean = token in commonVerbBasesForGluedSplit

  private fun isLikelyVerbTail(token: String): Boolean {
    if (token in commonVerbBasesForGluedSplit) return true
    if (token in protectedNonSplitWords || token in nonVerbWordsAfterMi) return false
    if (token.length < 2) return false
    val verbEndings = listOf("یم", "ید", "ند", "دم", "دی", "تم", "تی", "ست")
    return verbEndings.any { token.endsWith(it) && token.length >= it.length + 1 }
  }
}
