package com.fahadali.onemusic.engine.lyrics.letters

/**
 * Words of songs whose spelling no rule gives: in Roman because people have agreed on one ("main", "nahin", "pyar"), in Urdu because the
 * letter goes by where the word comes from (Arabic, Persian). "-" leaves a spelling to the rules ([RomanSpelling], [UrduSpelling]).
 */
internal object HindiWords {

    /** The last sound of a word that says how many or whose it is, for a word known without it. */
    class Ending(val hindi: String, val roman: String, val urdu: String)

    private val ENDINGS = listOf(Ending("ें", "ein", "یں"), Ending("ों", "on", "وں"), Ending("ी", "i", "ی"), Ending("े", "e", "ے"), Ending("ो", "o", "و"))

    private class Word(val roman: String?, val urdu: String?)

    fun roman(word: String): String? = find(word)?.roman

    fun urdu(word: String): String? = find(word)?.urdu

    /** [word] as a word known here and an ending, or null. */
    fun withEnding(word: String): Pair<String, Ending>? {
        val ending = ENDINGS.firstOrNull { word.endsWith(it.hindi) } ?: return null
        val stem = word.dropLast(ending.hindi.length)
        return if (stem.length > 1 && find(stem) != null) stem to ending else null
    }

    private val PRONOUNS = setOf("मुझ", "तुझ", "उस", "इस", "किस", "जिस", "हम", "तुम", "आप", "उन", "इन", "किन", "जिन", "सब", "मैं", "किसी", "उसी", "इसी", "खुद", "ख़ुद")
    private val BEHIND = setOf("ने", "से", "को", "का", "के", "की", "पे", "पर", "में")

    /** Words that end as "having done" does, and are not that. */
    private val NOT_DONE = setOf("चाकर", "मुकर", "नौकर", "ठोकर", "शंकर", "चक्कर", "टक्कर", "शक्कर", "जोकर", "मकर", "शकर", "पुकर")

    /** Words, or beginnings of them, whose ph is one: every other word that lyrics write with it has an f that lost its dot. */
    private val BREATHED = listOf("फिर", "फूल", "फुल", "फल", "फट", "फेर", "फेंक", "फैल", "फंस", "फंद", "फीक", "फूट", "फूंक", "फाग", "फाड़", "फोड़", "फन", "सफल", "विफल")

    /** [word] with the dot its f should have ("काफी" is kaafi). */
    fun dotted(word: String): String {
        if ('फ' !in word || "फ$DOT" in word || BREATHED.any { word.startsWith(it) }) return word
        return word.replace("फ", "फ$DOT")
    }

    /** What Hindi writes as one word and Urdu as two: "mujhse" (from me), "milkar" (having met). */
    fun pair(word: String): Pair<String, String>? {
        for (second in BEHIND) if (word.endsWith(second) && word.dropLast(second.length) in PRONOUNS) return word.dropLast(second.length) to second
        return if (word.endsWith("कर") && word.length > 3 && word !in NOT_DONE) word.dropLast(2) to "कर" else null
    }

    private fun find(word: String): Word? = exact[word] ?: undotted[word]

    private val exact: Map<String, Word> by lazy {
        LIST.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.associate { line ->
            val (hindi, roman, urdu) = line.split(' ', limit = 3)
            HindiLetters.plain(hindi) to Word(roman.takeIf { it != "-" }, urdu.takeIf { it != "-" })
        }
    }

    /** Lyrics leave out the dots under borrowed letters as often as not: a word is found without them, unless that is another word. */
    private val undotted: Map<String, Word> by lazy {
        exact.entries.filter { DOT in it.key && it.key !in ONLY_DOTTED }.associate { it.key.replace(DOT, "") to it.value }.filterKeys { it !in exact }
    }

    private const val DOT = "़"

    /** Without its dot it is another word: "saja" is adorned, "saza" punishment. */
    private val ONLY_DOTTED = setOf(HindiLetters.plain("सज़ा"))

    private const val LIST = """
        मैं main میں
        में mein میں
        मेरा mera میرا
        है hai ہے
        हैं hain ہیں
        हूँ hoon ہوں
        हूं hoon ہوں
        हो ho ہو
        था tha تھا
        थे the تھے
        थी thi تھی
        ये ye یہ
        यह ye یہ
        वो wo وہ
        वह wo وہ
        वोह wo وہ
        ना na نہ
        न na نہ
        नहीं nahin نہیں
        नही nahi نہیں
        कि ke کہ
        के ke کے
        की ki کی
        का ka کا
        को ko کو
        मैंने maine میں نے
        मैने maine میں نے
        तूने tune تو نے
        काफ़ी kaafi کافی
        बेगाना begana بیگانہ
        बेगाने begane بیگانے
        फ़रियाद faryad فریاد
        चाहे chahe چاہے
        से se سے
        पे pe پہ
        पर par پر
        ने ne نے
        भी bhi بھی
        ही hi ہی
        तो to تو
        जो jo جو
        और aur اور
        क्या kya کیا
        क्यों kyun کیوں
        क्यूं kyun کیوں
        क्यूँ kyun کیوں
        क्योंकि kyunke کیونکہ
        यूँ yun یوں
        यूं yun یوں
        कुछ kuch کچھ
        कोई koi کوئی
        कैसे kaise کیسے
        कौन kaun کون
        सब sab سب
        हर har ہر
        हम hum ہم
        हमें humein ہمیں
        हमको humko ہم کو
        हमने humne ہم نے
        हमसे humse ہم سے
        तुम tum تم
        तुम्हें tumhein تمہیں
        तुम्हारा tumhara تمہارا
        तुम्हारी tumhari تمہاری
        तुम्हारे tumhare تمہارے
        तुझे tujhe تجھے
        मुझे mujhe مجھے
        उन्हें unhein انہیں
        इन्हें inhein انہیں
        इक ik اک
        एक ek ایک
        दो do دو
        आज aaj آج
        कल kal کل
        अब ab اب
        जब jab جب
        तब tab تب
        कब kab کب
        कहीं kahin کہیں
        यहीं yahin یہیں
        वहीं wahin وہیں
        बहुत bohat بہت
        मगर magar مگر
        लेकिन lekin لیکن
        अगर agar اگر
        शायद shayad شاید
        ज़रा zara ذرا
        सिर्फ़ sirf صرف
        बस bas بس
        फिर phir پھر
        वैसे waise ویسے
        ऐसे aise ایسے
        साथ saath ساتھ
        पास paas پاس
        बाद baad بعد
        बिना bina بنا
        बिन bin بن
        बग़ैर baghair بغیر
        तरफ़ taraf طرف
        तरह tarah طرح
        जगह jagah جگہ
        वजह wajah وجہ
        सुबह subah صبح
        शाम shaam شام
        रात raat رات
        दिन din دن
        वक़्त waqt وقت
        वक्त waqt وقت
        लम्हा lamha لمحہ
        लम्हे lamhe لمحے
        पल pal پل
        साल saal سال
        उम्र umr عمر
        उमर umar عمر
        सदा sada سدا
        हमेशा hamesha ہمیشہ
        कभी kabhi کبھی
        अभी abhi ابھی
        प्यार pyar پیار
        प्यारा pyara پیارا
        इश्क़ ishq عشق
        मोहब्बत mohabbat محبت
        मुहब्बत mohabbat محبت
        महब्बत mohabbat محبت
        उल्फ़त ulfat الفت
        चाहत chahat چاہت
        आशिक़ aashiq عاشق
        आशिक़ी aashiqui عاشقی
        माशूक़ mashooq معشوق
        सनम sanam صنم
        दिलबर dilbar دلبر
        जानाँ jaana جاناں
        जानां jaana جاناں
        जानम janam جانم
        हमदम humdum ہمدم
        हमसफ़र humsafar ہمسفر
        हमनवा humnawa ہمنوا
        साजन sajan ساجن
        सजना sajna سجنا
        सजनी sajni سجنی
        पिया piya پیا
        माही mahi ماہی
        सोहणा sohna سوہنا
        सोहणी sohni سوہنی
        सोणिया soniya سوہنیا
        यार yaar یار
        यारा yaara یارا
        दोस्त dost دوست
        दिल dil دل
        जान jaan جان
        जाँ jaan جاں
        रूह rooh روح
        जिस्म jism جسم
        नज़र nazar نظر
        निगाह nigah نگاہ
        आँख aankh آنکھ
        आंख aankh آنکھ
        आँसू aansu آنسو
        आंसू aansu آنسو
        अश्क ashk اشک
        चेहरा chehra چہرہ
        चेहरे chehre چہرے
        लब lab لب
        होंठ honth ہونٹ
        होंठों honthon ہونٹوں
        ज़ुल्फ़ zulf زلف
        बाहें baahein بانہیں
        बाहों baahon بانہوں
        हाथ haath ہاتھ
        साँस saans سانس
        सांस saans سانس
        धड़कन dharkan دھڑکن
        धड़कनें dharkanein دھڑکنیں
        ख़्वाब khwab خواب
        ख्वाब khwab خواب
        ख़्वाहिश khwahish خواہش
        सपना sapna سپنا
        याद yaad یاد
        ख़याल khayal خیال
        ख्याल khayal خیال
        ख़्याल khayal خیال
        एहसास ehsaas احساس
        अहसास ehsaas احساس
        अरमान armaan ارمان
        उम्मीद umeed امید
        आरज़ू aarzoo آرزو
        तमन्ना tamanna تمنا
        हसरत hasrat حسرت
        ज़िंदगी zindagi زندگی
        ज़िन्दगी zindagi زندگی
        ज़िंदा zinda زندہ
        ज़िन्दा zinda زندہ
        मौत maut موت
        क़िस्मत qismat قسمت
        तक़दीर taqdeer تقدیر
        नसीब naseeb نصیب
        मुक़द्दर muqaddar مقدر
        क़यामत qayamat قیامت
        दुनिया duniya دنیا
        जहाँ jahan جہاں
        जहां jahan جہاں
        जहान jahan جہان
        कहाँ kahan کہاں
        यहाँ yahan یہاں
        वहाँ wahan وہاں
        ज़माना zamana زمانہ
        ज़माने zamane زمانے
        आसमान aasman آسمان
        आसमाँ aasman آسماں
        ज़मीन zameen زمین
        ज़मीं zameen زمیں
        चाँद chaand چاند
        चांद chaand چاند
        सितारा sitara ستارہ
        सितारे sitare ستارے
        सूरज sooraj سورج
        बारिश baarish بارش
        बादल badal بادل
        हवा hawa ہوا
        हुआ hua ہوا
        मौसम mausam موسم
        बहार bahar بہار
        सावन sawan ساون
        दरिया darya دریا
        समंदर samandar سمندر
        समन्दर samandar سمندر
        साहिल sahil ساحل
        किनारा kinara کنارہ
        रास्ता rasta راستہ
        रास्ते raste راستے
        राह raah راہ
        मंज़िल manzil منزل
        सफ़र safar سفر
        मुसाफ़िर musafir مسافر
        शहर shehar شہر
        गली gali گلی
        घर ghar گھر
        महफ़िल mehfil محفل
        दर्द dard درد
        ग़म gham غم
        ख़ुशी khushi خوشی
        ख़ुशियाँ khushiyan خوشیاں
        ख़ुश khush خوش
        ख़ुद khud خود
        ख़ुदा khuda خدا
        ख़ुदाया khudaya خدایا
        रब rabb رب
        रब्बा rabba ربا
        अल्लाह allah اللہ
        मौला maula مولا
        दुआ dua دعا
        इबादत ibadat عبادت
        सजदा sajda سجدہ
        सजदे sajde سجدے
        जन्नत jannat جنت
        ईमान imaan ایمان
        क़सम qasam قسم
        वादा wada وعدہ
        वादे wade وعدے
        वफ़ा wafa وفا
        बेवफ़ा bewafa بے وفا
        बेवफ़ाई bewafai بے وفائی
        बेक़रार beqarar بے قرار
        बेक़रारी beqarari بے قراری
        बेख़बर bekhabar بے خبر
        बेचैन bechain بے چین
        बेताब betaab بے تاب
        बेपनाह bepanah بے پناہ
        बेइंतहा beinteha بے انتہا
        बेइंतेहा beinteha بے انتہا
        इंतहा inteha انتہا
        इंतज़ार intezar انتظار
        इंतेज़ार intezar انتظار
        इन्तज़ार intezar انتظار
        इन्तेज़ार intezar انتظار
        ऐतबार aitbar اعتبار
        एतबार aitbar اعتبار
        यक़ीन yaqeen یقین
        इज़हार izhaar اظہار
        इक़रार iqrar اقرار
        इनकार inkaar انکار
        इंकार inkaar انکار
        इजाज़त ijazat اجازت
        ज़रूरत zaroorat ضرورت
        ज़रूरी zaroori ضروری
        ज़रूर zaroor ضرور
        आदत aadat عادت
        शिकायत shikayat شکایت
        शिकवा shikwa شکوہ
        शिकवे shikwe شکوے
        ख़फ़ा khafa خفا
        ख़ता khata خطا
        सज़ा saza سزا
        गुनाह gunah گناہ
        माफ़ maaf معاف
        माफ़ी maafi معافی
        जुदा juda جدا
        जुदाई judai جدائی
        तन्हा tanha تنہا
        तनहा tanha تنہا
        तन्हाई tanhai تنہائی
        तनहाई tanhai تنہائی
        अकेला akela اکیلا
        फ़ासला fasla فاصلہ
        फ़ासले fasle فاصلے
        दूरी doori دوری
        क़रीब qareeb قریب
        ख़ामोश khamosh خاموش
        ख़ामोशी khamoshi خاموشی
        ख़ाली khali خالی
        दीवाना deewana دیوانہ
        दीवाने deewane دیوانے
        दीवानी deewani دیوانی
        परवाना parwana پروانہ
        परवाने parwane پروانے
        मस्ताना mastana مستانہ
        अफ़साना afsana افسانہ
        अफ़साने afsane افسانے
        कहानी kahani کہانی
        क़िस्सा qissa قصہ
        क़िस्से qisse قصے
        राज़ raaz راز
        बात baat بات
        लफ़्ज़ lafz لفظ
        नाम naam نام
        आवाज़ aawaz آواز
        नग़मा naghma نغمہ
        साज़ saaz ساز
        अंदाज़ andaz انداز
        हुस्न husn حسن
        हसीन haseen حسین
        हसीं haseen حسیں
        ख़ूबसूरत khoobsurat خوبصورت
        सूरत surat صورت
        नूर noor نور
        नशा nasha نشہ
        नशे nashe نشے
        शराब sharab شراب
        शराबी sharabi شرابی
        मयख़ाना maikhana میخانہ
        जाम jaam جام
        साक़ी saqi ساقی
        होश hosh ہوش
        जादू jadoo جادو
        असर asar اثر
        हाल haal حال
        हालत halat حالت
        सवाल sawal سوال
        जवाब jawab جواب
        मतलब matlab مطلب
        हक़ haq حق
        हक़ीक़त haqeeqat حقیقت
        सच sach سچ
        झूठ jhooth جھوٹ
        झूठा jhootha جھوٹا
        ग़लत ghalat غلط
        सही sahi صحیح
        ख़बर khabar خبر
        ख़त khat خط
        इशारा ishara اشارہ
        इशारे ishare اشارے
        सहारा sahara سہارا
        तूफ़ान toofan طوفان
        आग aag آگ
        ख़ाक khaak خاک
        ख़ून khoon خون
        ज़ख़्म zakhm زخم
        ज़ख्म zakhm زخم
        दवा dawa دوا
        ज़हर zehar زہر
        शमा shama شمع
        रोशनी roshni روشنی
        रौशनी roshni روشنی
        अंधेरा andhera اندھیرا
        साया saya سایہ
        साये saye سائے
        आईना aaina آئینہ
        तस्वीर tasveer تصویر
        ख़ुशबू khushboo خوشبو
        फूल phool پھول
        गुलाब gulab گلاب
        काँटे kaante کانٹے
        रंग rang رنگ
        अजनबी ajnabi اجنبی
        अपना apna اپنا
        पराया paraya پرایا
        आदमी aadmi آدمی
        इंसान insaan انسان
        इन्सान insaan انسان
        लड़की larki لڑکی
        लड़का larka لڑکا
        लोग log لوگ
        लोगों logon لوگوں
        माँ maa ماں
        मां maa ماں
        बाबा baba بابا
        अच्छा acha اچھا
        अच्छी achi اچھی
        अच्छे ache اچھے
        बुरा bura برا
        सारा sara سارا
        पूरा poora پورا
        अधूरा adhoora ادھورا
        पहला pehla پہلا
        पहली pehli پہلی
        पहले pehle پہلے
        आख़िर aakhir آخر
        आख़िरी aakhri آخری
        ज़्यादा zyada زیادہ
        ज्यादा zyada زیادہ
        थोड़ा thora تھوڑا
        थोड़ी thori تھوڑی
        कम kam کم
        हद hadd حد
        क़दम qadam قدم
        दरवाज़ा darwaza دروازہ
        दरवाज़े darwaze دروازے
        पर्दा parda پردہ
        परदा parda پردہ
        होगा hoga ہوگا
        होगी hogi ہوگی
        होंगे honge ہوں گے
        गया gaya گیا
        आया aaya آیا
        आई aayi آئی
        आए aaye آئے
        किया kiya کیا
        दिया diya دیا
        लिया liya لیا
        लिए liye لیے
        लिये liye لیے
        चाहिए chahiye چاہیے
        चाहिये chahiye چاہیے
        दीजिए deejiye دیجیے
        कीजिए keejiye کیجیے
        शुक्रिया shukriya شکریہ
        सलाम salam سلام
        मुबारक mubarak مبارک
        ईद eid عید
        शादी shaadi شادی
        दुल्हन dulhan دلہن
        नाज़ naaz ناز
        अदा ada ادا
        अदाएँ adaein ادائیں
        अदाएं adaein ادائیں
        शरारत shararat شرارت
        मासूम masoom معصوم
        नादान nadan نادان
        नादानी nadani نادانی
        पागल pagal پاگل
        मजबूर majboor مجبور
        मशहूर mashhoor مشہور
        मंज़ूर manzoor منظور
        क़ुबूल qubool قبول
        कुबूल qubool قبول
        क़ुर्बान qurban قربان
        फ़िदा fida فدا
        फ़ना fana فنا
        तबाह tabah تباہ
        बर्बाद barbaad برباد
        बरबाद barbaad برباد
        आबाद aabad آباد
        आज़ाद aazad آزاد
        क़ैद qaid قید
        अंजाम anjaam انجام
        आग़ाज़ aaghaz آغاز
        इम्तिहान imtihan امتحان
        इम्तहान imtihan امتحان
        ताक़त taqat طاقت
        इज़्ज़त izzat عزت
        दौलत daulat دولت
        शोहरत shohrat شہرت
        सबर sabar صبر
        सब्र sabr صبر
        शुक्र shukr شکر
        फ़िक्र fikr فکر
        ज़िक्र zikr ذکر
        लाज laaj لاج
        शर्म sharm شرم
        ग़ुस्सा ghussa غصہ
        नफ़रत nafrat نفرت
        मतवाला matwala متوالا
        मतवाली matwali متوالی
        ਤੇਰਾ tera تیرا
        ਇਸ਼ਕ ishq عشق
        ਪਿਆਰ pyar پیار
        ਮੈਨੂੰ mainu مینوں
        ਤੈਨੂੰ tainu تینوں
        ਨਹੀਂ nahi نہیں
        ਵੇ ve وے
        ਨੀ ni نی
        ਦਾ da دا
        ਦੀ di دی
        ਦੇ de دے
        ਨੂੰ nu نوں
        ਸਾਨੂੰ sanu سانوں
        ਕੀ ki کی
        ਤੂੰ tu توں
        ਸੋਹਣਾ sohna سوہنا
        ਸੋਹਣੀ sohni سوہنی
    """
}
