package com.magicconch.survival.kb

/**
 * 한국어 외 언어(en zh ja es fr ru uk ar fa he tr)의 응급·구어체 키워드.
 * 내장 가이드는 한국어이므로, 다른 언어로 물어도 (1) 즉시 응급 카드가 뜨고 (2) 한국어 문서 용어가 검색어에 붙어 BM25 가 문서를 찾는다.
 * 사용자가 설정 언어와 다른 언어로 써도 되도록 언어 구분 없이 한꺼번에 검사한다. 입력은 소문자로 바꿔 비교한다.
 * 번역 키워드는 원어민 검수 전이다. 놓치는 표현은 여기에 추가한다.
 */
object MultiKeywords {
    private fun rx(vararg parts: String) = Regex(parts.joinToString("|"))

    // ---- 즉시 응급 카드(Triage 와 같은 문서 id) ----
    private val CPR = rx(
        "not breathing|stopped breathing|isn'?t breathing|no pulse|cardiac arrest|heart stopped|unresponsive|unconscious|passed out|(?<!(building|bridge|roof|house|wall|tunnel|ceiling) )(?<!(building|bridge|roof|house|wall|tunnel|ceiling) has )collapsed",
        "没有?呼吸|不呼吸|停止呼吸|心脏骤停|心跳停|昏迷|失去意识|不省人事|晕倒|倒下",
        "息をしていない|呼吸が止|心停止|心臓が止|意識(が)?(ない|なく)|倒れ",
        "no respira|dej[oó] de respirar|sin pulso|paro card[ií]aco|inconsciente|se desmay|colaps",
        "ne respire (plus|pas)|arr[eê]t cardiaque|inconscient|plus de pouls|s'est effondr|perdu connaissance",
        "не дыш|остановк\\w* (сердца|дыхани)|без сознани|потерял\\w* сознани|нет пульса",
        "не диха|зупинк\\w* (серця|дихання)|без свідомості|втратив\\w* свідомість|немає пульсу",
        "لا يتنفس|توقف(ت)? (التنفس|القلب)|توقف قلب|فاقد الوعي|فقد الوعي|بدون نبض|لا نبض",
        "نفس نمی|تنفس نمی|ایست قلبی|قلبش ایستاده|بیهوش|هوشیار نیست|نبض ندارد",
        "לא נושם|הפסיק לנשום|דום לב|חסר הכרה|איבד הכרה|אין דופק|התמוטט",
        "nefes (almıyor|almıyo)|nefesi (durdu|yok)|kalp durdu|bilinci yok|bilinçsiz|bayıldı|nabız yok",
    )
    private val CHOKING = rx(
        "choking|choked|stuck in (his|her|my|the) throat|swallowed.{0,10}wrong",
        "噎住|被噎|卡住喉咙|卡在喉咙|异物卡喉",
        "喉に(詰|つま)|窒息|誤嚥",
        "se atraganta|atragant|atorad\\w* en la garganta|ahog\\w* con",
        "s'étouffe|étouff|bloqué dans la gorge|fausse route",
        "подавил|поперхну|застрял\\w* в горле",
        "подавив|вдавив|поперхну|застрягл\\w* в горлі",
        "اختنق|يختنق|عالق في الحلق|غصّ|غص ب",
        "خفه شد|در گلو گیر|گلویش گیر",
        "נחנק|נתקע בגרון",
        "boğazına (kaçtı|takıldı)|boğazımda takıldı|boğazında takıldı|nefes borusu",
    )
    private val BLEEDING = rx(
        "bleeding (heavily|a lot|badly|out|profusely)|won.?t stop bleeding|bleeding won.?t stop|blood (everywhere|spurting|gushing)|severed|amputat|arterial|hemorrhag|losing (a lot of )?blood",
        "大出血|流血不止|血流不止|血喷|止不住血|血止不住|动脉出血|断肢|大量出血",
        "大量出血|出血が(止まら|止まり|ひどい)|血が止まら|血が噴|動脈|切断",
        "sangra mucho|hemorragia|no para de sangrar|sangrado (abundante|fuerte)|sangre a chorros|amput",
        "saigne (beaucoup|abondamment)|hémorragie|ne s.arrête pas de saigner|saignement ne s.arrête pas|saignement (abondant|important)|amput",
        "сильное кровотечение|кровотечени\\w* (не останавл|сильн)|кровь хлещ|истекает кров|не останавливается кров|ампутац",
        "сильна кровотеча|кровотеч\\w* не зупин|кров хлище|стікає кров|не зупиняється кров|ампутац",
        "نزيف (شديد|حاد)|ينزف (بشدة|كثيرا|كثير)|لا يتوقف النزيف|نزيف لا يتوقف|(?<!\\p{L})(ال)?بتر(?!\\p{L})",
        "خونریزی شدید|خون زیادی|خونریزی بند نمی|قطع عضو|خون فواره",
        "דימום (חזק|עז|כבד)|דם (שוטף|פורץ)|לא מפסיק לדמם|הדימום לא (נעצר|מפסיק)|מדמם (הרבה|חזק)|קטיעה",
        "şiddetli kanama|çok kan|kanama durmuyor|kanı durmuyor|kan fışkır|kan kaybediyor|ampute",
    )
    private val ANAPHYLAXIS = rx(
        "anaphylaxis|anaphylactic|allergic reaction|throat (swelling|closing)|swelling.{0,15}(face|throat|tongue)|stung.{0,40}(breath|swell|hives)|epipen",
        "过敏性休克|严重过敏|喉咙(肿|发紧)|过敏反应",
        "アナフィラキシー|アレルギー(反応|症状)|喉が(腫|はれ|閉)|蜂に刺",
        "anafilaxia|anafil[aá]ctic|reacci[oó]n al[eé]rgica|garganta (hinchada|cerr)|picadura.{0,20}(respir|hincha)",
        "anaphylax|choc anaphylactique|réaction allergique|gorge (qui )?(gonfle|se ferme)|piqûre.{0,20}(respir|gonfl)",
        "анафилакс|аллергическ\\w* (реакци|шок)|отек\\w* (горла|языка|лица)|укус\\w* (пчел|ос).{0,20}(дыш|отек)",
        "анафілакс|алергічн\\w* (реакці|шок)|набряк\\w* (горла|язика|обличчя)|укус\\w* (бджол|ос).{0,20}(диха|набряк)",
        "صدمة تحسسية|(?<!\\p{L})(ال)?تأق(?!\\p{L})|حساسية شديدة|تورم (الحلق|اللسان|الوجه)|لدغة.{0,20}(تنفس|تورم)",
        "آنافیلاکسی|شوک آلرژیک|حساسیت شدید|تورم (گلو|زبان|صورت)|نیش.{0,20}(نفس|ورم)",
        "אנפילקסיס|תגובה אלרגית|הגרון (נסגר|מתנפח)|נפיחות ב(גרון|לשון|פנים)|עקיצ\\w*.{0,20}(נשימה|נפיחות)",
        "anafilaksi|alerjik (şok|reaksiyon)|boğaz\\w* (şişiyor|kapan)|dil\\w* şiş|arı (soktu|sokması).{0,20}(nefes|şiş)",
    )
    private val DROWNING = rx(
        "drowning|drowned|fell (in|into) (the )?(water|river|lake|sea|ocean|pool)|swept away",
        "溺水|落水|掉(进|入)(水|河|海|湖)|被冲走",
        "溺れ|水に落ち|川に流|海に落ち|おぼれ",
        "se ahoga|ahogándose|cay[oó] (al|en el) (agua|r[ií]o|mar|lago)|arrastrad\\w* por la corriente",
        "se noie|noy[eé]|tombé (à l'eau|dans l'eau|dans la rivière)|emporté par le courant",
        "тонет|утонул|упал в воду|упал в реку|унесло течением",
        "тоне|втопи|впав у воду|впав у річку|віднесло течією",
        "يغرق|غرق|سقط في (الماء|النهر|البحر|البحيرة)|جرفه التيار",
        "غرق|در آب افتاد|به رودخانه افتاد|به دریا افتاد|آب برد",
        "טובע|(?<!\\p{L})טבע(ה|ו)?(?!\\p{L})|נפל למים|נפל לנהר|נפל לים|נסחף",
        "boğuluyor|boğuldu|suya düştü|denize düştü|nehre düştü|akıntıya kapıldı",
    )
    private val STROKE = rx(
        "(?<!heat )(?<!sun )(?<![a-z])stroke|face (is )?droop|facial droop|slurred speech|one side.{0,15}(weak|numb|paraly)",
        "中风|脑卒中|嘴歪|口角歪|说话不清|半身不遂|一侧.{0,4}(无力|麻木|瘫)",
        "脳卒中|脳梗塞|ろれつ|呂律|片側.{0,4}(麻痺|しびれ|力が入らな)|顔が(歪|垂)",
        "derrame cerebral|ictus|accidente cerebrovascular|habla (arrastrada|confusa)|cara ca[ií]da|un lado.{0,15}(d[eé]bil|paraliz|entumec)",
        "(^|\\s)avc(\\s|\\z|[.,!?])|accident vasculaire|parle (de façon )?(confuse|floue)|visage (qui )?(tombe|affaissé)|un côté.{0,15}(paralys|engourdi|faible)",
        "инсульт|перекосило лицо|речь (невнятн|нарушен)|онемел\\w* (одна|половин)|парализ",
        "інсульт|перекосило обличчя|мова (невиразн|порушен)|оніміл\\w* (половин|одна)|параліч",
        "سكتة دماغية|جلطة دماغية|التواء الوجه|كلام (غير واضح|متلعثم)|شلل (نصفي|في جانب)",
        "سکته مغزی|سکته|صورت کج|حرف زدن.{0,10}(مشکل|نامفهوم)|فلج",
        "שבץ|פנים (עקומות|מעוותות)|דיבור (מבולבל|לא ברור|משובש)|שיתוק|חולשה בצד אחד",
        "felç|(^|\\s)inme(\\s|\\z|[.,!?])|ağız (eğri|kaydı)|konuşma (bozuk|anlaşılmıyor)|bir (yanı|tarafı) (uyuş|güçsüz|felç)",
    )

    /** 위에서 아래 순서가 우선순위. Triage 의 한국어 규칙과 같다. */
    private val triageRules: List<Pair<Regex, String>> by lazy { listOf(
        CPR to "cpr",
        CHOKING to "choking",
        BLEEDING to "bleeding",
        ANAPHYLAXIS to "anaphylaxis",
        DROWNING to "drowning",
        STROKE to "stroke-heart",
        CHEST_PAIN to CHEST_PAIN_ID,
    ) } // CHEST_PAIN 이 아래에서 정의되므로 지연 초기화한다.

    /** 흉통 카드의 헤드라인 키. 문서는 stroke-heart 를 열지만 문구는 뇌졸중용(FAST)과 다르다. */
    const val CHEST_PAIN_ID = "chest-pain"

    fun triageArticle(text: String): String? {
        val t = text.lowercase()
        return triageRules.firstOrNull { it.first.containsMatchIn(t) }?.second
    }

    /** 응급 카드 한 줄 요약. 없는 언어는 null(호출 쪽이 한국어 원문을 쓴다). */
    fun headline(articleId: String, lang: String): String? = HEADLINES[articleId]?.get(lang)

    private val HEADLINES: Map<String, Map<String, String>> = mapOf(
        "chest-pain" to mapOf(
            "en" to "Crushing chest pain, sweating or shortness of breath: call emergency services now, rest and avoid exertion",
            "zh" to "胸口压榨样疼痛、出冷汗或呼吸困难：立即拨打急救电话，静坐休息，避免用力",
            "ja" to "胸を締めつける痛み・冷や汗・息苦しさ：すぐ救急に通報し、安静にして動かない",
            "es" to "Dolor opresivo en el pecho, sudor frío o falta de aire: llame a emergencias, repose y evite esfuerzos",
            "fr" to "Douleur thoracique serrante, sueurs ou essoufflement : appelez les secours, restez au repos",
            "ru" to "Давящая боль в груди, холодный пот или одышка: вызовите скорую, сохраняйте покой",
            "uk" to "Тиснучий біль у грудях, холодний піт або задишка: викличте швидку, зберігайте спокій",
            "ar" to "ألم ضاغط في الصدر أو تعرّق أو ضيق نفس: اتصل بالطوارئ فورًا وابقَ ساكنًا",
            "fa" to "درد فشارنده قفسه سینه، عرق سرد یا تنگی نفس: فوراً با اورژانس تماس بگیرید و استراحت کنید",
            "he" to "כאב לוחץ בחזה, הזעה קרה או קוצר נשימה: התקשרו מיד לחירום ונוחו",
            "tr" to "Göğüste sıkıştırıcı ağrı, soğuk terleme veya nefes darlığı: hemen acil servisi arayın, dinlenin",
        ),
        "cpr" to mapOf(
            "en" to "If not breathing and unresponsive: call emergency services now and start chest compressions",
            "zh" to "若无呼吸且无反应：立即拨打急救电话并开始胸外按压",
            "ja" to "息がなく反応がない場合：すぐ救急に通報し、胸骨圧迫を開始",
            "es" to "Si no respira y no responde: llame a emergencias y comience las compresiones torácicas",
            "fr" to "S'il ne respire pas et ne réagit pas : appelez les secours et commencez les compressions thoraciques",
            "ru" to "Если не дышит и не реагирует: вызовите скорую и начните непрямой массаж сердца",
            "uk" to "Якщо не дихає і не реагує: викличте швидку й почніть непрямий масаж серця",
            "ar" to "إن لم يتنفس ولا يستجيب: اتصل بالطوارئ فورًا وابدأ ضغطات الصدر",
            "fa" to "اگر نفس نمی‌کشد و پاسخ نمی‌دهد: فوراً با اورژانس تماس بگیرید و ماساژ قلبی را شروع کنید",
            "he" to "אם אינו נושם ואינו מגיב: התקשרו למוקד חירום והתחילו בעיסוי חזה",
            "tr" to "Nefes almıyor ve tepki vermiyorsa: hemen acil servisi arayın ve göğüs basısına başlayın",
        ),
        "choking" to mapOf(
            "en" to "Can't speak or breathe: 5 back blows, then 5 abdominal thrusts, repeat",
            "zh" to "无法说话或呼吸：拍背5次，再腹部冲击5次，反复进行",
            "ja" to "声が出せず息ができない：背部叩打5回→腹部突き上げ5回を繰り返す",
            "es" to "Si no puede hablar ni respirar: 5 golpes en la espalda y 5 compresiones abdominales, repita",
            "fr" to "S'il ne peut ni parler ni respirer : 5 tapes dans le dos, puis 5 compressions abdominales, en alternance",
            "ru" to "Не может говорить и дышать: 5 ударов по спине, затем 5 толчков в живот, повторяйте",
            "uk" to "Не може говорити й дихати: 5 ударів по спині, потім 5 поштовхів у живіт, повторюйте",
            "ar" to "إن لم يستطع الكلام أو التنفس: 5 ضربات على الظهر ثم 5 ضغطات على البطن وكرّر",
            "fa" to "اگر نمی‌تواند حرف بزند یا نفس بکشد: ۵ ضربه به پشت، سپس ۵ فشار به شکم، تکرار کنید",
            "he" to "אם אינו מדבר או נושם: 5 מכות בגב ואז 5 לחיצות בטן, וחזרו על כך",
            "tr" to "Konuşamıyor ve nefes alamıyorsa: 5 sırt vuruşu, ardından 5 karın itişi, tekrarlayın",
        ),
        "bleeding" to mapOf(
            "en" to "Press hard directly on the wound. For limb bleeding that won't stop, use a tourniquet",
            "zh" to "用力直接压住伤口；四肢出血不止时使用止血带",
            "ja" to "傷口を強く直接圧迫。止まらない手足の出血には止血帯",
            "es" to "Presione con fuerza directamente la herida. Si una extremidad sigue sangrando, use un torniquete",
            "fr" to "Comprimez fermement la plaie. Si un membre saigne sans s'arrêter, posez un garrot",
            "ru" to "Сильно прижмите рану. Если кровь из конечности не останавливается — наложите жгут",
            "uk" to "Сильно притисніть рану. Якщо кров із кінцівки не зупиняється — накладіть джгут",
            "ar" to "اضغط بقوة مباشرة على الجرح. إذا استمر نزيف الطرف فاستخدم رباطًا ضاغطًا",
            "fa" to "محکم روی زخم فشار دهید. اگر خونریزی دست یا پا بند نیامد از تورنیکه استفاده کنید",
            "he" to "לחצו חזק ישירות על הפצע. בדימום בגפה שלא נעצר — השתמשו בחוסם עורקים",
            "tr" to "Yaraya doğrudan sıkıca bastırın. Kol/bacak kanaması durmuyorsa turnike kullanın",
        ),
        "anaphylaxis" to mapOf(
            "en" to "Possible severe allergy: call emergency services; inject epinephrine into the thigh right away if available",
            "zh" to "疑似严重过敏：拨打急救电话，如有肾上腺素立即注射大腿外侧",
            "ja" to "重いアレルギーの疑い：救急に通報し、エピネフリンがあれば太ももにすぐ注射",
            "es" to "Posible alergia grave: llame a emergencias e inyecte epinefrina en el muslo de inmediato si la tiene",
            "fr" to "Allergie grave possible : appelez les secours et injectez l'adrénaline dans la cuisse si vous en avez",
            "ru" to "Возможна тяжёлая аллергия: вызовите скорую; при наличии адреналина сразу введите в бедро",
            "uk" to "Можлива тяжка алергія: викличте швидку; за наявності адреналіну одразу введіть у стегно",
            "ar" to "اشتباه حساسية شديدة: اتصل بالطوارئ واحقن الإبينفرين في الفخذ فورًا إن توفر",
            "fa" to "احتمال حساسیت شدید: با اورژانس تماس بگیرید و در صورت داشتن اپی‌نفرین فوراً به ران تزریق کنید",
            "he" to "חשד לאלרגיה קשה: התקשרו לחירום והזריקו אפינפרין לירך מיד אם יש",
            "tr" to "Ağır alerji şüphesi: acil servisi arayın; adrenalin varsa hemen uyluğa enjekte edin",
        ),
        "drowning" to mapOf(
            "en" to "Throw, reach, don't go in. Call emergency services (coast guard if at sea)",
            "zh" to "抛、伸、不要下水。拨打急救电话（海上请联系海上救援）",
            "ja" to "投げる・伸ばす・自分は入らない。救急に通報（海なら海上保安）",
            "es" to "Lance, extienda, no entre al agua. Llame a emergencias (guardacostas si es en el mar)",
            "fr" to "Lancez, tendez, n'y allez pas. Appelez les secours (garde-côtes en mer)",
            "ru" to "Бросьте, протяните, не входите в воду. Вызовите спасателей",
            "uk" to "Киньте, простягніть, не заходьте у воду. Викличте рятувальників",
            "ar" to "ألقِ، مُدّ، ولا تدخل الماء. اتصل بالطوارئ (خفر السواحل في البحر)",
            "fa" to "پرتاب کنید، دراز کنید، وارد آب نشوید. با اورژانس (در دریا گارد ساحلی) تماس بگیرید",
            "he" to "זרקו, הושיטו, אל תיכנסו למים. התקשרו לחירום (משמר החופים בים)",
            "tr" to "Atın, uzatın, suya girmeyin. Acil servisi arayın (denizde sahil güvenlik)",
        ),
        "stroke-heart" to mapOf(
            "en" to "Check FAST, call emergency services immediately and note the time symptoms started",
            "zh" to "检查FAST症状，立即拨打急救电话并记下发病时间",
            "ja" to "FASTを確認し、すぐ救急に通報。発症時刻を記録",
            "es" to "Compruebe FAST, llame a emergencias de inmediato y anote la hora de inicio",
            "fr" to "Vérifiez FAST, appelez les secours immédiatement et notez l'heure de début",
            "ru" to "Проверьте FAST, немедленно вызовите скорую и запишите время начала",
            "uk" to "Перевірте FAST, негайно викличте швидку й запишіть час початку",
            "ar" to "افحص علامات FAST واتصل بالطوارئ فورًا وسجّل وقت بدء الأعراض",
            "fa" to "علائم FAST را بررسی کنید، فوراً با اورژانس تماس بگیرید و زمان شروع را یادداشت کنید",
            "he" to "בדקו FAST, התקשרו מיד לחירום ורשמו את שעת תחילת הסימנים",
            "tr" to "FAST'i kontrol edin, hemen acil servisi arayın ve başlangıç saatini not edin",
        ),
    )

    // ---- 검색어 보강: 다른 언어 표현 → 한국어 문서 용어 ----
    private val CHEST_PAIN = rx(
        "chest (pain|pressure|tightness)|heart attack",
        "胸痛|胸闷|心脏病发",
        "胸が(痛|苦し)|胸痛|心筋梗塞",
        "dolor (de|en el) pecho|infarto|dolor tor[aá]cico",
        "douleur (dans|à) la poitrine|douleur thoracique|infarctus|crise cardiaque",
        "боль в груди|инфаркт|давит в груди",
        "біль у грудях|інфаркт|тисне в грудях",
        "ألم في الصدر|نوبة قلبية|احتشاء",
        "درد قفسه سینه|سکته قلبی|حمله قلبی",
        "כאב בחזה|התקף לב",
        "göğüs ağrısı|göğsüm sıkış|kalp krizi",
    )
    private val HEAD_INJURY = rx(
        "head (injury|trauma)|hit (my|his|her) head|concussion",
        "头部受伤|撞到头|脑震荡",
        "頭を(打|ぶつ)|頭部外傷|脳震盪",
        "golpe en la cabeza|traumatismo craneal|conmoci[oó]n",
        "coup (à|sur) la tête|traumatisme crânien|commotion",
        "удар\\w* головой|ударил\\w* голов|черепно-мозгов|сотрясение",
        "вдарив\\w* голов|удар по голові|черепно-мозков|струс мозку",
        "إصابة في الرأس|ضربة في الرأس|ارتجاج",
        "ضربه به سر|آسیب سر|ضربه مغزی",
        "מכה בראש|חבלת ראש|זעזוע מוח",
        "kafasını (çarp|vur)|kafa travması|beyin sarsıntısı",
    )
    private val BURN = rx(
        "\\bburn(s|ed|t)?\\b|scald|boiling (water|oil)",
        "烧伤|烫伤",
        "やけど|火傷",
        "quemadura|quem[oó]",
        "brûlure|brûlé|ébouillant",
        "ожог|обжёг|обжег|ошпарил",
        "опік|обпік|обпарив",
        "حرق|حروق|احترق",
        "سوختگی|سوخت",
        "כוויה|כוויות",
        "yanık|haşlan",
    )
    private val HYPOTHERMIA = rx(
        "hypothermia|freezing|so cold|shivering|frostbite",
        "失温|冻伤|冻僵|发抖",
        "低体温|凍傷|凍え|寒い.{0,4}震え",
        "hipotermia|congelaci[oó]n|mucho fr[ií]o|tiritando",
        "hypothermie|gelure|grelotte|très froid",
        "переохлажден|обморожен|замерза|дрожу от холода",
        "переохолодж|обмороженн|замерза|труситься від холоду",
        "انخفاض حرارة الجسم|قضمة الصقيع|أرتجف من البرد",
        "هیپوترمی|سرمازدگی|یخ زده|می‌لرزم",
        "היפותרמיה|כוויות קור|קופא מקור|רועד מקור",
        "hipotermi|donma|titriyorum|çok soğuk",
    )
    private val HEAT = rx(
        "heat ?stroke|heat exhaustion|sun ?stroke|dehydrat",
        "中暑|热射病|脱水",
        "熱中症|脱水",
        "golpe de calor|insolaci[oó]n|deshidrata",
        "coup de chaleur|insolation|déshydrat",
        "тепловой удар|солнечный удар|обезвоживан",
        "тепловий удар|сонячний удар|зневоднен",
        "ضربة شمس|ضربة حرارة|جفاف",
        "گرمازدگی|آفتاب‌زدگی|کم‌آبی",
        "מכת חום|מכת שמש|התייבשות",
        "sıcak çarpması|güneş çarpması|susuzluk",
    )
    private val SNAKE = rx(
        "snake|viper|adder",
        "被蛇咬|蛇咬|毒蛇",
        "ヘビ|蛇に咬|毒蛇",
        "serpiente|v[ií]bora|mordedura de (serpiente|culebra)",
        "serpent|vipère|morsure de serpent",
        "змея|змеи|укус змеи|гадюка",
        "змія|змії|укус змії|гадюка",
        "ثعبان|أفعى|لدغة أفعى",
        "مار|افعی|مارگزیدگی",
        "נחש|אפעה",
        "yılan|engerek",
    )
    private val FRACTURE = rx(
        "broken (bone|leg|arm|ankle)|fracture|sprain|twisted (my )?ankle|dislocat",
        "骨折|扭伤|脱臼",
        "骨折|捻挫|脱臼",
        "fractura|hueso roto|esguince|luxaci[oó]n",
        "fracture|os cassé|entorse|luxation",
        "перелом|вывих|растяжение",
        "перелом|вивих|розтягнення",
        "كسر|التواء|خلع",
        "شکستگی|پیچ خوردگی|در رفتگی",
        "שבר|נקע|פריקה",
        "kırık|burkul|çıkık",
    )
    private val LOST = rx(
        "(i'?m|we'?re|got) lost|lost my way|stranded|where am i",
        "迷路|被困|我在哪",
        "道に迷|遭難|ここはどこ",
        "estoy perdid|nos perdimos|me perd[ií]|d[oó]nde estoy",
        "je suis perdu|nous sommes perdus|égaré|où suis-je",
        "заблудил|потерялся|где я нахожусь",
        "заблукал|загубився|де я знаходжусь",
        "تائه|ضللت الطريق|أين أنا",
        "گم شده‌ام|گم شدم|راه را گم|کجا هستم",
        "אבדתי|הלכנו לאיבוד|איפה אני",
        "kayboldum|yolumu kaybettim|neredeyim",
    )
    private val WATER = rx(
        "drinking water|need water|find water|purify water|thirsty",
        "饮用水|找水|净化水|口渴",
        "飲み水|水が(ない|足りな)|喉が渇",
        "agua potable|necesito agua|sed\\b|purificar agua",
        "eau potable|besoin d'eau|soif|purifier l'eau",
        "питьевая вода|нужна вода|очистить воду|хочу пить",
        "питна вода|потрібна вода|очистити воду|хочу пити",
        "ماء الشرب|أحتاج ماء|عطشان|تنقية المياه",
        "آب آشامیدنی|آب لازم|تشنه|تصفیه آب",
        "מים לשתייה|צריך מים|צמא|טיהור מים",
        "içme suyu|su lazım|susadım|suyu arıt",
    )
    private val FIRE_START = rx(
        "(make|start|build|light) (a )?(fire|campfire)|firestarter",
        "生火|点火|篝火",
        "火をおこ|焚き火|火を付",
        "hacer fuego|encender (una )?fogata|prender fuego",
        "faire du feu|allumer un feu|feu de camp",
        "развести костёр|развести костер|разжечь огонь",
        "розпалити багаття|розвести вогонь",
        "إشعال النار|إيقاد نار|نار المخيم",
        "آتش روشن|روشن کردن آتش",
        "להדליק אש|מדורה",
        "ateş yak|kamp ateşi",
    )
    private val SHELTER = rx(
        "build (a )?shelter|where to sleep|sleep outside|bivouac",
        "搭建庇护所|露营过夜|在哪里睡",
        "シェルター|野宿|ビバーク",
        "construir (un )?refugio|d[oó]nde dormir|vivac",
        "construire un abri|où dormir|bivouac",
        "построить укрытие|где спать|ночёвка|ночевка",
        "побудувати укриття|де спати|ночівля",
        "بناء مأوى|أين أنام",
        "ساخت پناهگاه|کجا بخوابم",
        "לבנות מחסה|איפה לישון",
        "barınak yap|nerede uyu|bivak",
    )
    private val RESCUE_SIGNAL = rx(
        "\\bsos\\b|help me|rescue signal|signal for help|send help",
        "求救|救命|救援信号",
        "助けて|救助(要請|信号)",
        "ayuda|socorro|se[nñ]al de auxilio",
        "au secours|à l'aide|signal de détresse",
        "помогите|спасите|сигнал бедствия",
        "допоможіть|рятуйте|сигнал лиха",
        "النجدة|ساعدوني|إشارة استغاثة",
        "کمک|نجاتم دهید|علامت کمک",
        "הצילו|עזרה|אות מצוקה",
        "yardım edin|imdat|kurtarma sinyali",
    )
    private val EARTHQUAKE = rx(
        "earthquake|aftershock|building collaps",
        "地震|余震|房屋倒塌",
        "地震|余震|建物が崩",
        "terremoto|sismo|r[eé]plica",
        "tremblement de terre|séisme|réplique",
        "землетрясени|афтершок",
        "землетрус|афтершок",
        "زلزال|هزة ارتدادية",
        "زلزله|پس‌لرزه",
        "רעידת אדמה|רעש אדמה",
        "deprem|artçı",
    )
    private val FLOOD = rx(
        "flood|flash flood|landslide|rising water",
        "洪水|山洪|滑坡|泥石流",
        "洪水|土砂崩れ|浸水",
        "inundaci[oó]n|crecida|deslizamiento",
        "inondation|crue|glissement de terrain",
        "наводнен|паводок|оползен|потоп",
        "повінь|паводок|зсув|потоп",
        "فيضان|سيول|انهيار أرضي",
        "سیل|رانش زمین|آب‌گرفتگی",
        "שיטפון|הצפה|מפולת",
        "(?<!\\p{L})sel\\b|su baskını|heyelan|taşkın",
    )
    private val FIRE = rx(
        "(the )?(house|building|forest) is on fire|fire broke out|there'?s a fire|\\bwildfire|smoke inhalation",
        "着火|失火|火灾|山火",
        "火事|火災|山火事",
        "incendio|hay fuego|se incendi",
        "incendie|au feu|feu de forêt",
        "пожар|горит|лесной пожар",
        "пожежа|горить|лісова пожежа",
        "حريق|نشب حريق|حرائق الغابات",
        "آتش‌سوزی|حریق|آتش گرفت",
        "שריפה|פרצה אש",
        "yangın|ev yanıyor|orman yangını",
    )
    private val POISON = rx(
        "poison|ate (a )?(mushroom|plant|berries)|swallowed (bleach|chemical)|toxic",
        "中毒|误食|毒蘑菇",
        "中毒|毒キノコ|誤飲|誤食",
        "envenenamiento|intoxicaci[oó]n|hongo venenoso|seta venenosa",
        "empoisonn|intoxication|champignon vénéneux",
        "отравлен|ядовит\\w* гриб|съел\\w* ядовит",
        "отруєн|отруїв|отруйн\\w* гриб",
        "تسمم|فطر سام|نبات سام",
        "مسمومیت|قارچ سمی|گیاه سمی",
        "הרעלה|פטרייה רעילה",
        "zehirlen|zehirli mantar",
    )
    private val ANIMAL_BITE = rx(
        "(dog|cat|animal|boar|bear) bit|bitten by|rabies",
        "被狗咬|被动物咬|狂犬",
        "犬に咬|動物に咬|狂犬病",
        "mordedura de (perro|animal)|rabia|me mordi[oó]",
        "morsure de (chien|animal)|(?<!\\p{L})rage\\b|m'a mordu",
        "укус собаки|покусала собака|бешенство",
        "укус собаки|покусав собака|(?<!\\p{L})сказ\\b",
        "عضة كلب|عضّه كلب|داء الكلب",
        "گزش سگ|هاری|سگ گاز گرفت",
        "נשיכת כלב|כלבת|נשך אותי",
        "köpek ısırdı|kuduz|hayvan ısırığı",
    )
    private val BREATHING = rx(
        "(difficulty|trouble|hard to) breath|short of breath|shortness of breath|can'?t breathe|asthma",
        "呼吸困难|喘不上气|气短|哮喘",
        "息苦し|呼吸困難|息切れ|ぜんそく|喘息",
        "dificultad para respirar|falta de aire|me ahogo|asma",
        "difficulté à respirer|essoufflé|souffle court|asthme",
        "трудно дышать|одышка|не могу дышать|астма",
        "важко дихати|задишка|не можу дихати|астма",
        "صعوبة في التنفس|ضيق في التنفس|ربو",
        "تنگی نفس|نفس کم|نمی‌توانم نفس|آسم",
        "קשה לנשום|קוצר נשימה|אסתמה",
        "nefes darlığı|nefes alamıyorum|astım",
    )
    private val CHILDBIRTH = rx(
        "in labou?r|giving birth|water broke|contractions",
        "分娩|临产|羊水破|宫缩",
        "出産|陣痛|破水",
        "parto|contracciones|rompi[oó] fuente",
        "accouchement|contractions|perdu les eaux",
        "роды|схватки|отошли воды",
        "пологи|сутички|відійшли води",
        "ولادة|مخاض|انقباضات",
        "زایمان|درد زایمان|آب آمد",
        "לידה|צירים|ירידת מים",
        "doğum (yap|sancı)|doğuruyor|doğum başladı",
    )
    private val WAR = rx(
        "air ?raid|bombing|shelling|missile|nuclear|radiation|siren|war\\b|bunker",
        "空袭|轰炸|导弹|核辐射|防空警报|战争|避难所",
        "空襲|爆撃|ミサイル|放射能|空襲警報|戦争|避難所",
        "ataque a[eé]reo|bombardeo|misil|radiaci[oó]n|sirena|guerra|refugio antia[eé]reo",
        "raid a[eé]rien|bombardement|missile|radiation|sirène|guerre|(?<!\\p{L})abris?(?!\\p{L})",
        "воздушная тревога|обстрел|ракет|радиаци|сирена|война|бомбоубежище|укрытие",
        "повітряна тривога|обстріл|ракет|радіаці|сирена|війна|бомбосховище|укриття",
        "غارة جوية|قصف|صاروخ|إشعاع|صفارة إنذار|حرب|ملجأ",
        "حمله هوایی|بمباران|موشک|پرتو|آژیر|جنگ|پناهگاه",
        "התקפה אווירית|הפצצה|טיל|קרינה|אזעקה|מלחמה|מקלט",
        "hava saldırısı|bombardıman|füze|radyasyon|siren|savaş|sığınak",
    )

    /** 한국어 문서에서 쓰는 용어를 붙여 BM25 가 문서를 찾게 한다. 값은 [Synonyms] 한국어 규칙과 같은 문서를 가리킨다. */
    private val synonymRules: List<Pair<Regex, String>> = listOf(
        CPR to "심정지 심폐소생술 CPR 가슴압박 AED",
        DROWNING to "익수 구조",
        STROKE to "뇌졸중 FAST 마비",
        HEAD_INJURY to "머리 손상 뇌진탕 척추",
        CHEST_PAIN to "가슴통증 흉통 심근경색 협심증",
        CHOKING to "기도폐쇄 질식 하임리히",
        BLEEDING to "출혈 지혈 상처 지혈대",
        ANAPHYLAXIS to "벌 말벌 벌침 아나필락시스",
        BURN to "화상 데임",
        HYPOTHERMIA to "저체온증 보온",
        HEAT to "열사병 열탈진 탈수 폭염",
        SNAKE to "뱀 독사 살모사",
        ANIMAL_BITE to "동물 물림 광견병",
        LOST to "길 잃음 조난 방향 STOP 위치",
        WATER to "물 식수 정수 수원",
        FIRE_START to "불 점화 모닥불",
        SHELTER to "쉘터 야영 비박",
        RESCUE_SIGNAL to "구조 신호 119 SOS 신고",
        FRACTURE to "골절 부목 염좌",
        EARTHQUAKE to "지진 대피",
        FLOOD to "호우 침수 산사태",
        FIRE to "화재 대피 소화기 연기 산불",
        BREATHING to "호흡곤란",
        CHILDBIRTH to "분만 출산 임산부",
        POISON to "중독 독극물 독버섯 독초",
        WAR to "민방위 경보 대피소 방사능",
    )

    fun matches(q: String): Boolean {
        val t = q.lowercase()
        return synonymRules.any { it.first.containsMatchIn(t) }
    }

    /** 일치한 규칙의 한국어 문서 용어. 없으면 빈 문자열. */
    fun expansion(q: String): String {
        val t = q.lowercase()
        return synonymRules.filter { it.first.containsMatchIn(t) }.joinToString(" ") { it.second }
    }

    /** 불을 피우려는 말이 아니라 불이 난 상황인지(다국어). 불 피우기 문서가 화재 질문에 붙지 않게 한다. */
    fun isRealFire(q: String): Boolean = FIRE.containsMatchIn(q.lowercase())
}
