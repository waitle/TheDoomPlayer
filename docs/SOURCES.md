# 출처와 검증 상태

지식베이스(`app/src/main/assets/kb/`)는 AI(Claude)가 일반 지식으로 먼저 작성했고, 이후 아래 공신력 있는 자료로 **일부만** 대조했습니다.
"확인함"은 이 세션에서 해당 페이지를 실제로 읽고 수치·권고를 대조했다는 뜻입니다. "미확인"은 자료는 찾았지만 본문을 읽지 못했거나(접근 차단·용량 초과), 해당 수치가 읽은 범위에 없었다는 뜻입니다.
조사일: 2026-11-03.

## 1. 응급처치·심폐소생술

| 자료 | 용도 | 상태 |
|---|---|---|
| 질병관리청·대한심폐소생협회 「2025년 한국 심폐소생술 가이드라인」 (2026-01-29 발표). 보도자료: <https://www.kdca.go.kr/bbs/kdca/42/309906/artclView.do>, 브리핑: <https://www.kdca.go.kr/bbs/kdca/61/309912/artclView.do> | CPR, 기도폐쇄, 익수, 영아 | **보도자료까지 확인함.** 가이드라인 전문 PDF는 접근하지 못함(질병관리청 누리집 > 알림자료 > 홍보자료 > 교육자료에서 받을 수 있다고 안내됨) |
| IFRC *International First Aid, Resuscitation and Education Guidelines 2025* <https://www.ifrc.org/fr/media/78476> | 지혈·화상·아나필락시스·저혈당 등 일반인 응급처치 전반 | **미확인** (HTTP 403으로 본문 접근 불가) |
| ERC Guidelines 2025 (2025-10-22 발표) <https://www.erc.edu/science-research/guidelines/guidelines-2025/guidelines-2025-english> | 응급처치(First Aid), 기본소생술 | **미확인** (랜딩 페이지만 확인, 본문 PDF는 용량 제한으로 읽지 못함) |
| AHA 2025 Guidelines for CPR and ECC <https://international.heart.org/en/courses/aha-guidelines-cpr-ecc> | CPR 국제 기준 | **미확인** (제품 안내 페이지만 확인) |

### 이번 대조로 고친 내용
- 영아 CPR: 두 손가락 → **양손 감싼 두 엄지 가슴압박법** (2025 한국 가이드라인).
- 영아 기도폐쇄: 가슴 밀어내기를 두 손가락 → **한 손 손꿈치**로, 의식이 없어지면 즉시 CPR.
- 성인·소아 기도폐쇄: 복부 밀어내기 단독 → **등 두드리기 5회 → 복부 밀어내기 5회 반복** (2020년과 동일하다고 명시).
- 익수: "처음 5회 호흡"이라는 근거 없는 서술 삭제 → 교육받은 구조자는 인공호흡 포함 CPR, 배우지 않았거나 꺼리면 가슴압박만.

### 아직 공식 자료로 대조하지 못한 수치 (앱에는 일반 지식으로 쓰여 있음)
- 가슴압박 깊이 약 5cm·분당 100~120회·30:2 비율. 2025 한국 보도자료는 "기존 지침 유지"라고만 하고 수치를 적지 않았습니다.
- 지혈대 위치(상처 5~7cm 위), 지혈 압박 시간, 화상 냉각 20분, 저혈당 포도당 15~20g, 코피 10~15분, 심한 알레르기 처치, 경련 5분 기준 등 `01_emergency.md`, `02_firstaid_more.md` 대부분의 수치.

## 2. 야외·환경 응급

| 자료 | 상태 |
|---|---|
| Wilderness Medical Society, **동상** 2024 개정 (*Wilderness Environ Med* 2024;35(2):183-197, PMID 38577729) <https://pubmed.ncbi.nlm.nih.gov/38577729/> | 서지 확인. **본문 수치(재가온 수온·시간)는 초록에 없어 미확인** |
| WMS **저체온증** 2019 (PMID 31740369) <https://pubmed.ncbi.nlm.nih.gov/31740369/> | 서지 확인, 본문 미확인 |
| WMS **급성 고산병** 2024 (PMID 37833187) <https://pubmed.ncbi.nlm.nih.gov/37833187/> (2019판 PMID 31248818) | 서지 확인, 본문 미확인 |
| WMS **번개 손상**, **뱀 교상** 지침 | PubMed 검색으로 찾지 못함 → **미확인** (번개 30분 규칙, 뱀물림 처치는 공식 근거 없음) |

앱의 동상 "37~39℃ 물 30분", 고산병 "2,500m", 번개 "30초·30분" 같은 수치는 위 지침으로 확인된 것이 아닙니다.

## 3. 물 정수

| 항목 | 출처 | 상태 |
|---|---|---|
| 끓이기: 1분, 6,500ft(약 2,000m) 이상 3분 | CDC <https://www.cdc.gov/global-water-sanitation-hygiene/about/about-household-water-treatment.html> (게시 2024-04-22) | **확인함** |
| 락스: 1갤런당 8방울(약 1L당 2방울), 30분, 탁하면 거른 뒤 맑은 물만 | CDC 긴급 소독 문서(2009년 검토, 2018 보관본) <https://webharvest.gov/congress115th/20181203223401/https://www.cdc.gov/healthywater/drinking/travel/emergency_disinfection.html> | **확인함.** 락스 농도별 용량은 문서에 없음 → 앱은 "제품 농도 확인" 안내 |
| 이산화염소 정제: 설명서대로 쓰면 크립토스포리디움에도 효과 | CDC 위 현행 페이지 | **확인함.** 접촉시간 수치는 문서에 없음 → 앱에서 삭제 |
| 햇빛 소독: 6~8시간(맑음)/이틀(흐림) | CDC 위 현행 페이지 | **확인함** |
| 요오드 용량 | — | 근거 못 찾아 수치 삭제, "설명서 따르기"로 수정 |
| WHO TNE 05 *Emergency treatment of drinking water at the point of use* | <https://wedc-knowledge.lboro.ac.uk/resources/who_notes/WHO_TNE_05_Emergency_treatment_of_drinking_water_at_the_point_of_use.pdf> | **미확인** (PDF 텍스트 추출 실패) |

## 4. 생존·재난

| 자료 | 상태 |
|---|---|
| 국민재난안전포털 국민행동요령(지진·홍수·산불·태풍·응급처치) <https://www.safekorea.go.kr> | 구성만 확인, **본문 미확인**. 앱의 재난 문서는 이 자료로 대조되지 않음 |
| US Army FM 4-25.11 *First Aid* (2002, 공개 배포) <https://irp.fas.org/doddir/milmed/first.pdf> | 위치만 확인, **본문 미확인**. 미 정부 문서이나 판본·재배포 조건은 직접 확인 필요 |
| US Army FM 21-76 *Survival* | 판본(1957, 1970~90s, FM 3-05.70)마다 저작권 표기가 달라 **재배포 전 확인 필요**. 앱에는 본문을 포함하지 않았음 |

## 다음 단계 (권장)

1. 2025 한국 CPR 가이드라인 **전문 PDF**를 받아 압박 깊이·속도·비율, 응급처치 7개 주제(가슴통증, 뇌졸중, 천식, 아나필락시스, 경련, 쇼크, 실신)를 문서별로 대조.
2. IFRC 2025 지침(접근 차단됨)을 브라우저로 받아 지혈·화상·저혈당·뱀물림 수치 대조.
3. 국민재난안전포털 국민행동요령으로 지진·홍수·산불·태풍·민방위 문서 대조.
4. 대조 후 각 KB 문서 끝에 `출처: …, 확인일: …`를 표기하고, 대조하지 못한 문서에는 앱 안에서 "검수 전" 배지를 표시.
5. 의료인·산악구조 전문가 검수.
