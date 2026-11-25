"""도감 독 정보(app/src/main/assets/fieldguide/toxins.json) 생성기. 실행: python -I tools/field_guide/toxins.py app/src/main/assets/fieldguide/toxins.json"""
import json, sys

ER_KO = "119에 신고하거나 응급실로 간다."
ER_EN = "Call 119 or go to an emergency room."
SAMPLE_KO = "억지로 토하게 하지 말고, 먹고 남은 것이나 사진을 가져간다. 같이 먹은 사람도 모두 진료를 받는다."
SAMPLE_EN = "Do not induce vomiting. Bring what is left (or a photo). Everyone who ate it should be seen too."

P = {}
def prof(pid, ko, en):
    P[pid] = {"ko": dict(zip(("toxin", "symptoms", "aid"), ko)), "en": dict(zip(("toxin", "symptoms", "aid"), en))}

# ── 버섯 ──
prof("amatoxin",
 ("아마톡신(α-아마니틴). 익히거나 말려도 없어지지 않는다.",
  "6~24시간 뒤 심한 구토·물설사·복통. 하루쯤 나아진 듯하다가 2~4일째 간부전·신부전(황달, 출혈, 의식 저하).",
  "증상이 없거나 나아 보여도 바로 " + ER_KO + " " + SAMPLE_KO),
 ("Amatoxins (α-amanitin). Not destroyed by cooking or drying.",
  "Severe vomiting, watery diarrhea and cramps 6–24 h later. A seeming recovery after about a day, then liver and kidney failure on day 2–4 (jaundice, bleeding, confusion).",
  ER_EN + " Go even with no symptoms or if they seem to pass. " + SAMPLE_EN))
prof("norleucine",
 ("알렌성 노르류신(2-아미노-4,5-헥사디엔산).",
  "수시간 안에 구토·설사, 1~3일 뒤 소변이 줄며 급성 신부전과 간 손상.",
  ER_KO + " " + SAMPLE_KO),
 ("Allenic norleucine (2-amino-4,5-hexadienoic acid).",
  "Vomiting and diarrhea within hours; 1–3 days later less urine, acute kidney failure and liver damage.",
  ER_EN + " " + SAMPLE_EN))
prof("rhabdo",
 ("시클로프로펜카르복실산.",
  "30분~수시간 뒤 구토·설사, 이어 근육통·근력 저하, 콜라색 소변(횡문근융해), 호흡곤란·부정맥.",
  "바로 " + ER_KO + " 수액 치료가 늦으면 신장이 손상된다. " + SAMPLE_KO),
 ("Cyclopropene carboxylic acid.",
  "Vomiting and diarrhea within 30 min to hours, then muscle pain and weakness, cola-colored urine (rhabdomyolysis), breathing and heart problems.",
  ER_EN + " Early IV fluids protect the kidneys. " + SAMPLE_EN))
prof("trichothecene",
 ("트리코테센계 곰팡이독(사트라톡신 등). 만지기만 해도 피부에 해롭다.",
  "만지면 피부가 붉게 붓고 벗겨진다. 먹으면 30분 안에 구토·설사·복통, 이후 혈구 감소, 피부 벗겨짐, 탈모, 여러 장기 손상.",
  "만졌으면 비누와 물로 바로 씻는다. 먹었으면 바로 " + ER_KO + " " + SAMPLE_KO),
 ("Trichothecene mycotoxins (satratoxins). Harmful even to touch.",
  "Touch: red, swollen, peeling skin. Eaten: vomiting, diarrhea and pain within 30 min, then low blood counts, skin peeling, hair loss and multi-organ damage.",
  "If touched, wash with soap and water at once. If eaten: " + ER_EN + " " + SAMPLE_EN))
prof("gyromitrin",
 ("지로미트린(몸속에서 모노메틸히드라진으로 바뀜). 삶는 김을 마셔도 중독될 수 있다.",
  "6~12시간 뒤 구토·설사·복통, 두통, 어지럼. 심하면 경련, 간 손상, 용혈.",
  ER_KO + " 경련하면 주변의 위험한 것을 치우고 옆으로 눕힌다. " + SAMPLE_KO),
 ("Gyromitrin (turns into monomethylhydrazine). Steam from boiling can poison too.",
  "Vomiting, diarrhea, cramps, headache and dizziness 6–12 h later. Severe cases: seizures, liver damage, hemolysis.",
  ER_EN + " During a seizure clear the area and lay them on their side. " + SAMPLE_EN))
prof("paxillus",
 ("면역 반응을 일으키는 항원. 여러 번 먹은 뒤 갑자기 중독된다. 날것은 위장 독.",
  "수시간 안에 구토·설사·복통, 이어 적혈구가 깨져 검붉은 소변, 창백, 신부전.",
  ER_KO + " " + SAMPLE_KO),
 ("An antigen that triggers an immune reaction, often after earlier meals without trouble. Raw, it also irritates the gut.",
  "Vomiting, diarrhea and pain within hours, then red cells break down: dark urine, pallor, kidney failure.",
  ER_EN + " " + SAMPLE_EN))
prof("acromelic",
 ("아크로멜산.",
  "먹고 하루~일주일 뒤 손발 끝이 붉게 붓고 불에 덴 듯 극심하게 아프다. 한 달 이상 갈 수 있다.",
  "병원에서 진료받는다. " + SAMPLE_KO),
 ("Acromelic acid.",
  "1–7 days later, fingers and toes turn red and swollen with severe burning pain that can last over a month.",
  "See a doctor. " + SAMPLE_EN))
prof("muscarine",
 ("무스카린.",
  "15분~2시간 안에 땀·침·눈물이 쏟아지고, 동공이 작아지며, 맥이 느려진다. 구토·설사, 가래가 많아져 숨이 차다.",
  ER_KO + " 해독제(아트로핀)는 병원에 있다. " + SAMPLE_KO),
 ("Muscarine.",
  "Within 15 min–2 h: heavy sweating, drooling and tears, small pupils, slow pulse, vomiting, diarrhea, wheezing from secretions.",
  ER_EN + " Hospitals have the antidote (atropine). " + SAMPLE_EN))
prof("ibotenic",
 ("이보텐산·무시몰.",
  "30분~2시간 안에 어지럼, 술 취한 듯 비틀거림, 혼란·환각, 흥분하거나 깊이 잠듦, 근육 경련. 심하면 경련·혼수.",
  ER_KO + " 혼자 두지 말고 다치지 않게 지킨다. " + SAMPLE_KO),
 ("Ibotenic acid and muscimol.",
  "Within 30 min–2 h: dizziness, drunken staggering, confusion and hallucinations, agitation or deep sleep, muscle twitching. Severe: seizures, coma.",
  ER_EN + " Don't leave them alone; keep them from hurting themselves. " + SAMPLE_EN))
prof("psilocybin",
 ("환각 성분(실로시빈 등).",
  "20분~1시간 안에 환각, 불안·공포, 동공 확대, 빠른 맥. 대개 4~6시간이면 가라앉는다.",
  "조용하고 안전한 곳에 두고 혼자 두지 않는다. 심하게 흥분하거나 의식이 흐리면 " + ER_KO),
 ("Hallucinogens (psilocybin and related).",
  "Within 20–60 min: hallucinations, anxiety or panic, large pupils, fast pulse. Usually fades in 4–6 h.",
  "Keep them somewhere calm and safe, not alone. If very agitated or drowsy: " + ER_EN))
prof("coprine",
 ("코프린(술과 함께일 때만 중독).",
  "먹기 전후로 술을 마시면 5~30분 안에 얼굴이 붉어지고, 가슴이 두근거리며, 두통·구토가 난다. 먹고 2~3일(최대 5일)은 술도 위험하다.",
  "술을 끊고 쉰다. 가슴 통증이나 어지럼이 심하면 " + ER_KO),
 ("Coprine (toxic only with alcohol).",
  "Alcohol before or after eating causes flushing, pounding heart, headache and vomiting within 5–30 min. Alcohol stays risky for 2–3 days (up to 5).",
  "Stop drinking and rest. If there is chest pain or bad dizziness: " + ER_EN))
prof("illudin",
 ("일루딘 S.",
  "30분~3시간 안에 심한 구토·설사·복통. 심하면 탈수.",
  "물을 조금씩 자주 마신다. 구토가 멈추지 않거나 기운이 없으면 " + ER_KO + " " + SAMPLE_KO),
 ("Illudin S.",
  "Severe vomiting, diarrhea and cramps within 30 min–3 h. Severe cases: dehydration.",
  "Sip water often. If vomiting won't stop or they are weak: " + ER_EN + " " + SAMPLE_EN))
GI_AID_KO = "물을 조금씩 자주 마셔 탈수를 막는다. 먹고 6시간 넘게 지나 증상이 시작됐거나 여러 버섯을 섞어 먹었으면 치명적인 독일 수 있으니 바로 " + ER_KO + " " + SAMPLE_KO
GI_AID_EN = "Sip water often to avoid dehydration. If symptoms began more than 6 h after eating, or several kinds were eaten, it may be a deadly species: " + ER_EN + " " + SAMPLE_EN
prof("gi_mushroom",
 ("위장을 자극하는 독(종마다 다름).",
  "30분~3시간 안에 구토·설사·복통. 심하면 탈수.",
  GI_AID_KO),
 ("Gut irritants (varies by species).",
  "Vomiting, diarrhea and cramps within 30 min–3 h. Severe cases: dehydration.",
  GI_AID_EN))
prof("raw_hemolysin",
 ("날것에 든 용혈성 단백. 충분히 익히면 없어진다.",
  "날로 먹거나 덜 익혀 먹으면 구토·설사·복통, 드물게 용혈(검붉은 소변).",
  "물을 조금씩 자주 마신다. 소변 색이 짙어지면 병원에 간다."),
 ("Heat-sensitive hemolysins in the raw mushroom.",
  "Raw or undercooked: vomiting, diarrhea and cramps; rarely hemolysis (dark urine).",
  "Sip water often. If urine turns dark, see a doctor."))
prof("mushroom_generic",
 ("",
  "종에 따라 다르다. 수시간 안의 구토·설사가 흔하고, 6시간 넘게 지나 시작되면 간·신장을 해치는 치명적인 독일 수 있다.",
  ER_KO + " " + SAMPLE_KO),
 ("",
  "Varies by species. Vomiting and diarrhea within hours are common; symptoms starting after more than 6 h can mean a deadly liver or kidney toxin.",
  ER_EN + " " + SAMPLE_EN))

# ── 식물 ──
CPR_KO = "숨을 쉬지 않으면 심폐소생술을 한다."
CPR_EN = "If they stop breathing, start CPR."
prof("aconitine",
 ("아코니틴. 뿌리(초오·부자)가 가장 독하다.",
  "10분~2시간 안에 입·혀가 저리고 화끈거리며 손발 저림, 구토, 식은땀, 어지럼, 불규칙한 맥, 저혈압. 수시간 안에 심정지로 죽을 수 있다.",
  "바로 " + ER_KO + " " + CPR_KO + " " + SAMPLE_KO),
 ("Aconitine. The root is the most toxic.",
  "Within 10 min–2 h: tingling and burning of mouth and tongue, numb limbs, vomiting, sweating, dizziness, irregular pulse, low blood pressure. Can stop the heart within hours.",
  ER_EN + " " + CPR_EN + " " + SAMPLE_EN))
prof("veratrum",
 ("베라트룸 알칼로이드(제르빈 등).",
  "30분~수시간 안에 구토, 복통, 어지럼, 느린 맥, 저혈압, 의식 저하.",
  "바로 " + ER_KO + " " + SAMPLE_KO),
 ("Veratrum alkaloids (jervine and others).",
  "Within 30 min–hours: vomiting, abdominal pain, dizziness, slow pulse, low blood pressure, drowsiness.",
  ER_EN + " " + SAMPLE_EN))
prof("tropane",
 ("트로판 알칼로이드(아트로핀·스코폴라민).",
  "30분~수시간 안에 입 마름, 동공 확대, 얼굴이 붉고 뜨거움, 빠른 맥, 소변이 안 나옴, 혼란·환각·흥분.",
  ER_KO + " 시원한 곳에 두고 다치지 않게 지킨다. " + SAMPLE_KO),
 ("Tropane alkaloids (atropine, scopolamine).",
  "Within 30 min–hours: dry mouth, large pupils, hot flushed skin, fast pulse, unable to urinate, confusion, hallucinations, agitation.",
  ER_EN + " Keep them cool and safe from injury. " + SAMPLE_EN))
prof("cardiac",
 ("강심배당체(심장에 작용하는 독).",
  "수시간 안에 구토·설사, 어지럼, 시야가 흐리거나 노랗게 보임, 느리거나 불규칙한 맥. 심정지로 이어질 수 있다.",
  "바로 " + ER_KO + " " + CPR_KO + " " + SAMPLE_KO),
 ("Cardiac glycosides (heart toxins).",
  "Within hours: vomiting, diarrhea, dizziness, blurred or yellow vision, slow or irregular pulse. Can lead to cardiac arrest.",
  ER_EN + " " + CPR_EN + " " + SAMPLE_EN))
prof("taxine",
 ("탁신. 빨간 과육만 빼고 씨·잎·껍질이 모두 독하다.",
  "1시간 안팎에 어지럼, 구토, 동공 확대, 느리거나 불규칙한 맥, 경련, 갑작스러운 심정지.",
  "바로 " + ER_KO + " " + CPR_KO + " " + SAMPLE_KO),
 ("Taxines. Seeds, leaves and bark are toxic; only the red flesh is not.",
  "Around 1 h: dizziness, vomiting, large pupils, slow or irregular pulse, seizures, sudden cardiac arrest.",
  ER_EN + " " + CPR_EN + " " + SAMPLE_EN))
prof("ricin",
 ("리신(씨). 씹어 먹었을 때 위험하다.",
  "수시간~하루 뒤 심한 구토·설사(피가 섞임), 탈수, 이어 간·신장 손상.",
  ER_KO + " " + SAMPLE_KO),
 ("Ricin (in the seeds). Dangerous when chewed.",
  "Hours to a day later: severe vomiting and bloody diarrhea, dehydration, then liver and kidney damage.",
  ER_EN + " " + SAMPLE_EN))
prof("cicutoxin",
 ("시쿠톡신. 뿌리줄기가 가장 독하다.",
  "15~60분 안에 구토, 침 흘림, 되풀이되는 경련 발작, 호흡곤란. 수시간 안에 죽을 수 있다.",
  "바로 " + ER_KO + " 경련 중에는 입에 아무것도 넣지 말고 주변을 치운 뒤 옆으로 눕힌다. " + SAMPLE_KO),
 ("Cicutoxin. The rootstock is the most toxic.",
  "Within 15–60 min: vomiting, drooling, repeated seizures, trouble breathing. Can kill within hours.",
  ER_EN + " During a seizure put nothing in the mouth, clear the area, lay them on their side. " + SAMPLE_EN))
prof("grayanotoxin",
 ("그라야노톡신.",
  "수분~2시간 안에 입 저림, 침, 구토, 어지럼, 느린 맥, 저혈압.",
  ER_KO + " " + SAMPLE_KO),
 ("Grayanotoxins.",
  "Within minutes–2 h: numb mouth, drooling, vomiting, dizziness, slow pulse, low blood pressure.",
  ER_EN + " " + SAMPLE_EN))
prof("oxalate_raphide",
 ("수산칼슘 바늘 결정과 자극 성분.",
  "씹자마자 입·혀·목이 타듯 아프고 붓는다. 침을 흘리고 삼키기 어렵다. 심하면 목이 부어 숨이 막힌다.",
  "입을 헹구고 찬물을 조금 마신다. 숨쉬기나 삼키기가 힘들면 바로 " + ER_KO),
 ("Calcium oxalate needles and irritants.",
  "Immediate burning pain and swelling of mouth, tongue and throat, drooling, trouble swallowing. Severe swelling can block breathing.",
  "Rinse the mouth and sip cold water. If breathing or swallowing is hard: " + ER_EN))
prof("protoanemonin",
 ("프로토아네모닌(즙).",
  "즙이 닿으면 피부가 붉어지고 물집이 생긴다. 먹으면 입·목이 화끈거리고 구토·설사·복통.",
  "피부는 물로 씻는다. 먹었으면 입을 헹구고 병원에 간다. 많이 먹었거나 증상이 심하면 " + ER_KO),
 ("Protoanemonin (in the sap).",
  "Sap on skin causes redness and blisters. Eaten: burning mouth and throat, vomiting, diarrhea, abdominal pain.",
  "Wash skin with water. If eaten, rinse the mouth and see a doctor; if a lot or symptoms are severe: " + ER_EN))
prof("urushiol",
 ("우루시올(옻 성분). 태운 연기도 위험하다.",
  "닿고 1~2일 뒤 가렵고 붉은 발진과 물집(줄 모양). 연기를 마시면 기도가 붓는다.",
  "바로 비누와 물로 씻고 옷·도구도 씻는다. 긁지 않는다. 얼굴·눈·넓은 부위이거나 숨이 차면 병원에 간다."),
 ("Urushiol. Smoke from burning it is dangerous too.",
  "1–2 days after contact: itchy red rash and blisters, often in streaks. Inhaled smoke can swell the airway.",
  "Wash skin, clothes and tools with soap and water right away. Don't scratch. See a doctor if face, eyes or large areas are affected, or breathing is hard."))
prof("lycorine",
 ("리코린 등 알칼로이드. 알뿌리가 가장 독하다.",
  "30분~수시간 안에 구토, 침, 설사, 복통. 많이 먹으면 저혈압·떨림.",
  "병원에 간다. 증상이 심하면 " + ER_KO + " " + SAMPLE_KO),
 ("Lycorine and related alkaloids. The bulb is the most toxic.",
  "Within 30 min–hours: vomiting, drooling, diarrhea, abdominal pain. Large amounts: low blood pressure, tremor.",
  "See a doctor; if severe: " + ER_EN + " " + SAMPLE_EN))
prof("isoquinoline",
 ("이소퀴놀린 알칼로이드(켈리도닌·프로토핀 등). 줄기의 즙에 많다.",
  "구토·복통·설사, 어지럼, 졸림. 즙은 피부를 자극한다. 오래 먹으면 간이 상할 수 있다.",
  "즙이 묻었으면 물로 씻는다. 먹었으면 병원에 간다. " + SAMPLE_KO),
 ("Isoquinoline alkaloids (chelidonine, protopine). Concentrated in the sap.",
  "Vomiting, abdominal pain, diarrhea, dizziness, drowsiness. Sap irritates skin. Repeated use can harm the liver.",
  "Wash off sap with water. If eaten, see a doctor. " + SAMPLE_EN))
prof("opioid",
 ("모르핀 등 아편 알칼로이드(덜 익은 열매의 유액).",
  "졸림, 동공이 아주 작아짐, 느리고 얕은 호흡, 의식 저하. 숨이 멎을 수 있다.",
  "깨워 두고 호흡을 지켜본다. " + ER_KO + " " + CPR_KO),
 ("Morphine and other opium alkaloids (latex of unripe pods).",
  "Drowsiness, pinpoint pupils, slow shallow breathing, unresponsiveness. Breathing can stop.",
  "Keep them awake and watch their breathing. " + ER_EN + " " + CPR_EN))
prof("phytolacca",
 ("사포닌과 피톨라카톡신. 뿌리가 가장 독하다(인삼·도라지로 오인).",
  "2~6시간 안에 심한 구토·설사, 복통, 입이 화끈거림. 심하면 저혈압, 경련.",
  ER_KO + " " + SAMPLE_KO),
 ("Saponins and phytolaccatoxin. The root is the most toxic (mistaken for ginseng).",
  "Within 2–6 h: severe vomiting, diarrhea, cramps, burning mouth. Severe: low blood pressure, seizures.",
  ER_EN + " " + SAMPLE_EN))
prof("solanine",
 ("솔라닌(덜 익은 초록 열매와 잎).",
  "수시간 안에 구토·설사, 복통, 두통, 어지럼. 심하면 혼란.",
  "물을 조금씩 마시고 병원에 간다. 어린이가 열매를 여럿 먹었으면 " + ER_KO),
 ("Solanine (unripe green berries and leaves).",
  "Within hours: vomiting, diarrhea, abdominal pain, headache, dizziness. Severe: confusion.",
  "Sip water and see a doctor. If a child ate several berries: " + ER_EN))
prof("euphorbia",
 ("디테르펜 에스테르(하얀 유액).",
  "유액이 닿으면 피부가 붉어지고 물집. 눈에 들어가면 심한 통증과 각막 손상. 먹으면 입이 화끈거리고 구토·설사.",
  "흐르는 물로 오래 씻는다. 눈은 15분 넘게 씻고 병원에 간다."),
 ("Diterpene esters (the white latex).",
  "Latex on skin: redness and blisters. In the eye: severe pain and corneal damage. Eaten: burning mouth, vomiting, diarrhea.",
  "Rinse with running water for a long time; eyes for over 15 min, then see a doctor."))
prof("aristolochic",
 ("아리스톨산. 신장을 망가뜨리고 암을 일으킨다.",
  "먹고 바로는 구토 정도이지만, 오래 먹으면(약초·한약재) 서서히 신부전과 요로 암이 생긴다.",
  "먹지 않는다. 먹었으면 병원에서 신장 검사를 받는다."),
 ("Aristolochic acid. Damages kidneys and causes cancer.",
  "Little more than nausea at first; repeated use (as an herbal remedy) leads to kidney failure and urinary tract cancer.",
  "Don't eat it. If eaten, have kidney tests at a hospital."))
prof("cycasin",
 ("사이카신(씨).",
  "수시간 안에 구토·설사, 이후 간 손상, 경련.",
  ER_KO + " " + SAMPLE_KO),
 ("Cycasin (in the seeds).",
  "Vomiting and diarrhea within hours, then liver damage and seizures.",
  ER_EN + " " + SAMPLE_EN))
prof("saponin",
 ("사포닌 등 위장 자극 성분.",
  "구토·설사·복통. 많이 먹으면 탈수.",
  "물을 조금씩 자주 마시고 병원에 간다. " + SAMPLE_KO),
 ("Saponins and other gut irritants.",
  "Vomiting, diarrhea, abdominal pain. Large amounts: dehydration.",
  "Sip water often and see a doctor. " + SAMPLE_EN))
prof("cyanogenic",
 ("시안 배당체(몸속에서 시안화물이 생김)와 알칼로이드.",
  "구토, 두통, 어지럼, 숨참, 심하면 경련·의식 저하.",
  ER_KO + " " + SAMPLE_KO),
 ("Cyanogenic glycosides (release cyanide) and alkaloids.",
  "Vomiting, headache, dizziness, shortness of breath; severe: seizures, unconsciousness.",
  ER_EN + " " + SAMPLE_EN))
prof("furocoumarin",
 ("푸로쿠마린(햇빛과 반응)과 간을 해치는 성분.",
  "즙이 묻은 피부가 햇빛을 받으면 하루쯤 뒤 화상처럼 붉어지고 물집. 먹으면 구토, 오래 먹으면 간 손상.",
  "즙이 묻었으면 씻고 며칠 햇빛을 가린다. 먹었으면 병원에 간다."),
 ("Furocoumarins (react with sunlight) and liver toxins.",
  "Sap on skin plus sunlight gives a burn-like rash and blisters about a day later. Eaten: vomiting; repeated use can harm the liver.",
  "Wash off sap and keep the skin out of the sun for a few days. If eaten, see a doctor."))
prof("oxalate",
 ("옥살산(수산).",
  "많이 먹으면 입·위가 쓰리고 구토·설사. 오래 많이 먹으면 혈중 칼슘이 떨어지고(근육 경련) 신장이 상한다.",
  "적게, 데쳐서 먹는다. 많이 먹고 증상이 있으면 병원에 간다."),
 ("Oxalic acid.",
  "Large amounts: sore mouth and stomach, vomiting, diarrhea. Large amounts over time: low blood calcium (cramps) and kidney damage.",
  "Eat little, and blanched. If a lot was eaten and there are symptoms, see a doctor."))
prof("fern",
 ("티아미나아제(비타민 B1 분해). 고사리는 발암 성분 프타퀼로사이드도 있다.",
  "날것이나 덜 처리한 것을 많이·오래 먹으면 비타민 B1 결핍(무기력, 손발 저림)과 위장 장애.",
  "날로 먹지 않는다. 삶아서 물에 우려낸 뒤 적당히 먹는다."),
 ("Thiaminase (destroys vitamin B1). Bracken also has the carcinogen ptaquiloside.",
  "Raw or poorly prepared, eaten often: vitamin B1 deficiency (weakness, numb limbs) and stomach upset.",
  "Never raw. Boil, soak in water, and eat in moderation."))
prof("colchicine",
 ("자라면서 콜히친 등 독성이 생긴다. 어린순만 먹는다.",
  "30분~수시간 안에 구토·설사·복통. 많이 먹으면 여러 장기 손상.",
  "어린순만 데쳐서 우려 먹는다. 증상이 있으면 병원에 간다."),
 ("Colchicine-like toxins develop as it grows; only young shoots are eaten.",
  "Vomiting, diarrhea and cramps within 30 min–hours. Large amounts: multi-organ damage.",
  "Eat only young shoots, blanched and soaked. See a doctor if symptoms appear."))
prof("ginkgo",
 ("씨의 긴콜톡신(4'-O-메틸피리독신). 열매 껍질은 피부염을 일으킨다.",
  "많이 먹으면(어린이는 몇 알로도) 1~12시간 뒤 구토, 경련, 의식 저하. 껍질이 닿으면 가렵고 붉은 발진.",
  "날로 먹지 않고, 익혀서 어른도 하루 10알 이하로 먹는다. 경련하면 " + ER_KO),
 ("Ginkgotoxin (4'-O-methylpyridoxine) in the seed. The fruit pulp causes dermatitis.",
  "Too many seeds (a few for a child): vomiting, seizures and drowsiness 1–12 h later. Pulp on skin: itchy red rash.",
  "Never raw; cooked, adults at most about 10 a day. If seizures: " + ER_EN))
prof("tannin",
 ("타닌.",
  "우리지 않고 먹으면 떫고 구토·변비. 많이 먹으면 신장에 부담.",
  "껍질을 벗겨 잘게 부순 뒤 물을 갈아 가며 여러 번 우려서 먹는다."),
 ("Tannins.",
  "Unleached: bitter, nausea and constipation. Large amounts strain the kidneys.",
  "Shell, crush and soak in several changes of water before eating."))
prof("pyrrolizidine",
 ("피롤리지딘 알칼로이드(간 독).",
  "한 번에는 증상이 거의 없지만, 오래 많이 먹으면 간이 상한다.",
  "데쳐서 물에 우려낸 뒤 가끔만 먹는다."),
 ("Pyrrolizidine alkaloids (liver toxins).",
  "Little effect at once; eaten often over time they damage the liver.",
  "Blanch and soak, and eat only now and then."))
prof("plant_generic",
 ("",
  "입·목 자극, 구토·설사·복통이 흔하다. 종에 따라 심장·신경 증상이 올 수 있다.",
  "입을 헹구고 병원에 간다. 의식이 흐리거나 맥이 이상하면 " + ER_KO + " " + SAMPLE_KO),
 ("",
  "Mouth and throat irritation, vomiting, diarrhea and abdominal pain are common; some species affect the heart or nerves.",
  "Rinse the mouth and see a doctor. If drowsy or the pulse is abnormal: " + ER_EN + " " + SAMPLE_EN))

# ── 뱀 ──
SNAKE_AID_KO = "움직이지 않게 안정시키고 물린 팔다리를 부목으로 고정해 심장보다 낮게 둔다. 반지·시계를 빼고 바로 " + ER_KO + " 상처를 째거나 입으로 빨지 않고, 꽉 묶거나 얼음을 대지 않는다."
SNAKE_AID_EN = "Keep them still, splint the limb and keep it below heart level. Remove rings and watches. " + ER_EN + " Don't cut or suck the wound, apply a tight tourniquet or ice."
prof("pitviper",
 ("살모사류 독(조직을 녹이고 피가 굳는 것을 막는 효소).",
  "수분 안에 물린 곳이 타듯 아프고 붓고 멍이 퍼진다. 구토, 어지럼, 출혈, 저혈압. 드물게 시야 흐림·눈꺼풀 처짐, 신부전.",
  SNAKE_AID_KO),
 ("Pit viper venom (tissue-destroying and anticoagulant enzymes).",
  "Within minutes: burning pain, swelling and spreading bruising at the bite; vomiting, dizziness, bleeding, low blood pressure. Rarely blurred vision, droopy eyelids, kidney failure.",
  SNAKE_AID_EN))
prof("rhabdophis",
 ("뒷어금니의 출혈독과 목덜미 독샘(눈에 튀면 염증).",
  "처음엔 거의 아프지 않다가 수시간~하루 뒤 잇몸·소변·멍 출혈, 피가 굳지 않음, 신부전.",
  "증상이 없어도 병원에 간다. " + SNAKE_AID_KO + " 독이 눈에 튀었으면 물로 15분 넘게 씻는다."),
 ("Rear-fang hemorrhagic venom, plus neck glands that spray irritant into the eyes.",
  "Little pain at first; hours to a day later bleeding gums, blood in urine, bruising, blood that won't clot, kidney failure.",
  "Go to hospital even without symptoms. " + SNAKE_AID_EN + " If venom hits the eyes, rinse with water for over 15 min."))
prof("seasnake",
 ("신경독·근육독.",
  "물린 곳은 별로 아프지 않다. 30분~수시간 뒤 근육통·뻣뻣함, 눈꺼풀 처짐, 삼키기·말하기 어려움, 콜라색 소변, 호흡 마비.",
  "물 밖으로 데려와 움직이지 않게 하고, 물린 팔다리를 붕대로 단단히 감아 고정한다. 바로 " + ER_KO + " 숨이 약하면 인공호흡을 한다."),
 ("Neurotoxic and myotoxic venom.",
  "Little pain at the bite. 30 min–hours later: muscle pain and stiffness, droopy eyelids, trouble swallowing and speaking, cola-colored urine, breathing paralysis.",
  "Get them out of the water and keep still; wrap the limb firmly with a bandage and splint it. " + ER_EN + " If breathing weakens, give rescue breaths."))

# ── 위험 동물 ──
ANA_KO = "숨이 차거나, 온몸에 두드러기가 나거나, 입술·목이 붓거나, 어지러우면 바로 " + ER_KO + " 에피네프린 자가주사기가 있으면 바로 쓴다."
ANA_EN = "If there is wheezing, hives all over, swollen lips or throat, or dizziness: " + ER_EN + " Use an epinephrine auto-injector if available."
prof("wasp",
 ("말벌·쌍살벌 독(여러 번 쏠 수 있다).",
  "쏘인 곳이 아프고 붓는다. 알레르기가 있으면 수분~30분 안에 전신 두드러기, 입술·목 부음, 숨참, 실신(아나필락시스). 수십 방 쏘이면 근육·신장 손상.",
  "벌집에서 멀리 벗어난다. 쏘인 곳을 씻고 차갑게 한다. " + ANA_KO + " 머리·목이나 여러 곳을 쏘였으면 병원에 간다."),
 ("Wasp and hornet venom (they can sting repeatedly).",
  "Pain and swelling at the sting. If allergic, within minutes–30 min: hives all over, swollen lips/throat, wheezing, fainting (anaphylaxis). Dozens of stings can damage muscle and kidneys.",
  "Get well away from the nest. Wash and cool the sting. " + ANA_EN + " See a doctor after stings to the head or neck or many stings."))
prof("bee",
 ("꿀벌 독(멜리틴 등). 침이 피부에 남는다.",
  "쏘인 곳이 아프고 붓는다. 알레르기가 있으면 수분~30분 안에 전신 두드러기, 입술·목 부음, 숨참, 실신(아나필락시스).",
  "남은 침은 손톱이나 카드로 긁어 빨리 빼낸다. 씻고 차갑게 한다. " + ANA_KO),
 ("Honeybee venom (melittin). The stinger stays in the skin.",
  "Pain and swelling at the sting. If allergic, within minutes–30 min: hives all over, swollen lips/throat, wheezing, fainting (anaphylaxis).",
  "Scrape the stinger out quickly with a fingernail or card. Wash and cool. " + ANA_EN))
prof("caterpillar",
 ("독털·독가시.",
  "닿은 곳이 따갑고 가려우며 붉은 발진이 난다. 쐐기나방 애벌레는 전기가 오는 듯 아프다. 털이 눈에 들어가면 염증.",
  "문지르지 말고 테이프로 털을 떼어 낸 뒤 비누와 흐르는 물로 씻고 차갑게 한다. 눈에 들어갔으면 물로 씻고 병원에 간다."),
 ("Urticating hairs or venomous spines.",
  "Stinging, itchy red rash where touched; slug caterpillars cause an electric-shock pain. Hairs in the eye cause inflammation.",
  "Don't rub. Lift hairs off with tape, then wash with soap and running water and cool. If in the eye, rinse and see a doctor."))
prof("jellyfish",
 ("자포의 독.",
  "닿은 자리에 채찍 모양의 통증과 발진. 심하면 근육 경련, 구토, 숨참, 쇼크.",
  "물 밖으로 나와 바닷물로 씻는다(민물·알코올은 쓰지 않는다). 남은 촉수는 장갑이나 핀셋으로 떼고 문지르지 않는다. 참을 만큼 뜨거운 물(약 45℃)에 20분 담그면 덜 아프다. 숨이 차거나 의식이 흐리면 " + ER_KO),
 ("Venom from stinging cells.",
  "Whip-like lines of pain and rash. Severe: muscle cramps, vomiting, trouble breathing, shock.",
  "Leave the water and rinse with seawater (not fresh water or alcohol). Remove tentacles with gloves or tweezers; don't rub. Soaking in water as hot as tolerable (about 45 °C) for 20 min eases pain. If breathing is hard or they are drowsy: " + ER_EN))
prof("fishspine",
 ("지느러미 가시의 독(열에 약한 단백 독).",
  "찔린 곳이 극심하게 아프고 붓는다. 구토, 어지럼, 심하면 저혈압.",
  "보이는 가시 조각을 뺀다. 화상을 입지 않을 만큼 뜨거운 물(약 45℃)에 30~90분 담근다. 감염과 남은 가시 때문에 병원에 간다."),
 ("Venom in the fin spines (a heat-sensitive protein).",
  "Intense pain and swelling at the wound; vomiting, dizziness; severe: low blood pressure.",
  "Remove visible spine pieces. Soak in water as hot as tolerable without burning (about 45 °C) for 30–90 min. See a doctor for infection and retained spines."))
prof("tetrodotoxin",
 ("테트로도톡신(먹었을 때). 익혀도 없어지지 않는다.",
  "10분~3시간 안에 입술·혀 저림, 손발 저림, 구토, 말이 어눌해짐, 근육 마비, 호흡 마비. 의식은 끝까지 있을 수 있다.",
  "바로 " + ER_KO + " 숨이 약하면 인공호흡을 계속한다(호흡만 도와주면 살 수 있다). " + SAMPLE_KO),
 ("Tetrodotoxin (when eaten). Not destroyed by cooking.",
  "Within 10 min–3 h: numb lips and tongue, numb limbs, vomiting, slurred speech, paralysis, breathing paralysis; often fully conscious.",
  ER_EN + " If breathing weakens, keep giving rescue breaths; supported breathing saves lives. " + SAMPLE_EN))
prof("conotoxin",
 ("코노톡신(독침).",
  "찔린 곳이 아프고 저리다가 수십 분 안에 마비가 퍼지고 숨이 멎을 수 있다.",
  "움직이지 않게 하고 찔린 팔다리를 붕대로 단단히 감아 고정한다. 바로 " + ER_KO + " 숨이 약하면 인공호흡을 한다."),
 ("Conotoxins (venomous harpoon).",
  "Pain and numbness at the sting, then spreading paralysis within tens of minutes; breathing can stop.",
  "Keep still; wrap the limb firmly with a bandage and splint it. " + ER_EN + " If breathing weakens, give rescue breaths."))
prof("cantharidin",
 ("칸타리딘(체액).",
  "닿고 수시간 뒤 물집. 먹으면 입·위가 타는 듯 아프고 피 섞인 소변, 신장 손상.",
  "비누와 물로 씻고 물집은 터뜨리지 않는다. 먹었으면 " + ER_KO),
 ("Cantharidin (body fluid).",
  "Blisters a few hours after contact. Swallowed: burning mouth and stomach, bloody urine, kidney damage.",
  "Wash with soap and water; don't pop blisters. If swallowed: " + ER_EN))
prof("pederin",
 ("페데린(눌려 터진 체액).",
  "12~36시간 뒤 닿은 자리에 화끈거리는 줄 모양 물집. 눈을 비비면 결막염.",
  "몸에 앉으면 누르지 말고 불어 내거나 털어 낸다. 닿았으면 비누와 물로 씻는다. 눈에 들어갔으면 물로 씻고 병원에 간다."),
 ("Pederin (fluid from a crushed beetle).",
  "12–36 h later: burning, streak-shaped blisters. Rubbing the eyes causes conjunctivitis.",
  "Blow or brush it off; don't crush it. Wash contact areas with soap and water. If in the eye, rinse and see a doctor."))
prof("centipede",
 ("지네 독.",
  "물린 곳이 심하게 아프고 붉게 붓는다. 드물게 전신 알레르기.",
  "씻고 차갑게 한다. " + ANA_KO),
 ("Centipede venom.",
  "Severe pain, redness and swelling at the bite; rarely a whole-body allergic reaction.",
  "Wash and cool. " + ANA_EN))
prof("tick",
 ("독보다 감염이 문제(중증열성혈소판감소증후군·라임병 등).",
  "물리고 1~2주 안에 고열, 구토·설사, 심한 피로, 출혈 경향. 물린 자리 주변에 붉은 반점이 퍼질 수 있다.",
  "핀셋으로 머리 가까이 잡고 비틀지 말고 천천히 똑바로 당겨 뺀 뒤 소독한다. 2주 안에 열이 나면 물린 사실을 알리고 진료받는다."),
 ("Infection more than venom (SFTS, Lyme disease and others).",
  "Within 1–2 weeks: high fever, vomiting, diarrhea, severe fatigue, bleeding tendency; a red rash may spread around the bite.",
  "Grip it close to the head with tweezers and pull straight out slowly without twisting; disinfect. If fever comes within 2 weeks, see a doctor and mention the bite."))
prof("large_animal",
 ("독은 없다. 들이받기·물기·할퀴기가 위험하다.",
  "깊은 상처, 큰 출혈, 골절. 상처 감염(파상풍·광견병)이 흔하다.",
  "등을 보이고 뛰지 말고 마주 본 채 천천히 물러난다. 다쳤으면 눌러서 지혈하고 상처를 깨끗한 물로 씻은 뒤 병원에 간다."),
 ("No venom. Charging, biting and clawing are the danger.",
  "Deep wounds, heavy bleeding, fractures. Wound infection (tetanus, rabies) is common.",
  "Don't turn and run; face it and back away slowly. If injured, press to stop bleeding, rinse the wound with clean water and get medical care."))

SPECIES = {
 # 버섯
 "Amanita virosa": "amatoxin", "Amanita verna": "amatoxin", "Amanita phalloides": "amatoxin", "Amanita subjunquillea": "amatoxin",
 "Amanita abrupta": "norleucine", "Amanita sphaerobulbosa": "norleucine",
 "Russula subnigricans": "rhabdo", "Trichoderma cornu-damae": "trichothecene", "Paxillus involutus": "paxillus",
 "Paralepistopsis acromelalga": "acromelic", "Omphalotus japonicus": "illudin",
 "Amanita muscaria": "ibotenic", "Amanita pantherina": "ibotenic", "Amanita melleiceps": "ibotenic",
 "Pseudosperma rimosum": "muscarine", "Mycena pura": "muscarine",
 "Coprinopsis atramentaria": "coprine", "Ampulloclitocybe clavipes": "coprine",
 "Amanita rubescens": "raw_hemolysin", "Amanita fulva": "raw_hemolysin", "Laetiporus sulphureus": "raw_hemolysin",
 "Hypholoma fasciculare": "gi_mushroom", "Amanita citrina": "gi_mushroom", "Amanita spissacea": "gi_mushroom",
 "Amanita farinosa": "gi_mushroom", "Amanita orientifulva": "gi_mushroom", "Amanita rubrovolvata": "gi_mushroom",
 "Hygrocybe conica": "gi_mushroom", "Coprinellus micaceus": "gi_mushroom", "Coprinellus disseminatus": "gi_mushroom",
 "Trametopsis cervina": "gi_mushroom", "Aleuria aurantia": "gi_mushroom", "Lacrymaria lacrymabunda": "gi_mushroom",
 "Tapinella panuoides": "gi_mushroom", "Gymnopus dryophilus": "gi_mushroom", "Pholiota squarrosa": "gi_mushroom",
 "Stropharia aeruginosa": "gi_mushroom",
 # 식물
 "Taxus cuspidata": "taxine", "Ricinus communis": "ricin", "Cicuta virosa": "cicutoxin",
 "Convallaria keiskei": "cardiac", "Digitalis purpurea": "cardiac", "Nerium oleander": "cardiac", "Adonis amurensis": "cardiac",
 "Pieris japonica": "grayanotoxin", "Papaver somniferum": "opioid", "Papaver rhoeas": "isoquinoline",
 "Chelidonium asiaticum": "isoquinoline", "Hylomecon vernalis": "isoquinoline", "Coreanomecon hylomeconoides": "isoquinoline",
 "Lamprocapnos spectabilis": "isoquinoline",
 "Pinellia ternata": "oxalate_raphide", "Aristolochia contorta": "aristolochic", "Cycas revoluta": "cycasin",
 "Paris verticillata": "saponin", "Trillium camschatcense": "saponin", "Fatsia japonica": "saponin", "Styrax japonicus": "saponin",
 "Nandina domestica": "cyanogenic", "Dictamnus dasycarpus": "furocoumarin", "Caltha palustris": "protoanemonin",
 "Pulsatilla cernua": "protoanemonin", "Hepatica asiatica": "protoanemonin",
 "Oxalis corniculata": "oxalate", "Chenopodium album": "oxalate",
 "Pteridium latiusculum": "fern", "Osmunda japonica": "fern", "Equisetum arvense": "fern",
 "Hemerocallis fulva": "colchicine", "Ginkgo biloba": "ginkgo",
 "Petasites japonicus": "pyrrolizidine", "Farfugium japonicum": "pyrrolizidine",
 "Rhabdophis lateralis": "rhabdophis", "Laticauda semifasciata": "seasnake",
}
GENUS = {
 "Inocybe": "muscarine", "Gymnopilus": "psilocybin", "Panaeolus": "psilocybin", "Psilocybe": "psilocybin",
 "Gyromitra": "gyromitrin", "Entoloma": "gi_mushroom", "Russula": "gi_mushroom", "Ramaria": "gi_mushroom",
 "Tricholoma": "gi_mushroom", "Scleroderma": "gi_mushroom", "Chlorophyllum": "gi_mushroom", "Leucocoprinus": "gi_mushroom",
 "Aconitum": "aconitine", "Veratrum": "veratrum", "Datura": "tropane", "Scopolia": "tropane", "Hyoscyamus": "tropane",
 "Rhododendron": "grayanotoxin", "Toxicodendron": "urushiol", "Arisaema": "oxalate_raphide", "Symplocarpus": "oxalate_raphide",
 "Ranunculus": "protoanemonin", "Anemonoides": "protoanemonin", "Anemonastrum": "protoanemonin", "Clematis": "protoanemonin",
 "Lycoris": "lycorine", "Narcissus": "lycorine", "Corydalis": "isoquinoline", "Phytolacca": "phytolacca",
 "Solanum": "solanine", "Euphorbia": "euphorbia", "Rumex": "oxalate", "Quercus": "tannin",
 "Gloydius": "pitviper",
}
GROUP = {
 "Vespidae": "wasp", "Apis": "bee", "Lymantriinae": "caterpillar", "Limacodidae": "caterpillar", "Cnidaria": "jellyfish",
 "Scorpaenidae": "fishspine", "Synanceiidae": "fishspine", "Plotosidae": "fishspine", "Tetraodontidae": "tetrodotoxin",
 "Conidae": "conotoxin", "Meloidae": "cantharidin", "Paederus": "pederin", "Scolopendridae": "centipede", "Ixodida": "tick",
 "Sus scrofa": "large_animal", "Ursidae": "large_animal",
}
FALLBACK = {"mushroom": "mushroom_generic", "plant_toxic": "plant_generic"}

for m in (SPECIES, GENUS, GROUP, FALLBACK):
    for k, v in m.items():
        assert v in P, (k, v)
out = {"profiles": P, "species": SPECIES, "genus": GENUS, "group": GROUP, "fallback": FALLBACK}
with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as f:
    json.dump(out, f, ensure_ascii=False, indent=1)
    f.write("\n")
print(len(P), "profiles")
