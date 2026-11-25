# -*- coding: utf-8 -*-
"""게임 이름·소개 문자열(strings_nest_games.xml, 영어·한국어)을 표에서 만든다. 다른 언어는 영어로 대체된다."""
import io, os
G = {
 "ttt": ("Tic-tac-toe", "Three in a row", "틱택토", "세 칸 잇기"),
 "drop4": ("Drop Four", "Drop discs, line up four", "드롭 포", "원반을 떨어뜨려 넷 잇기"),
 "flip": ("Flip Discs", "Sandwich and flip the other side", "뒤집기", "상대 돌을 끼워 뒤집기"),
 "checkers": ("Checkers", "Forced captures, crown your men", "체커", "잡기는 의무, 끝줄에서 킹"),
 "go9": ("Go 9×9", "Surround territory on a small board", "바둑 9줄", "작은 판에서 집 차지하기"),
 "xiangqi": ("Chinese Chess", "Xiangqi: generals, cannons and chariots", "중국 장기", "샹치: 궁·포·차"),
 "five": ("Five in a Row · Duel", "Line up five with a friend", "오목 대전", "친구와 다섯 잇기"),
 "chess": ("Chess · Duel", "Full rules, with a friend", "체스 대전", "정식 규칙, 친구와 둘이 두기"),
 "battleship": ("Battleship", "Hide your fleet, sink theirs", "군함 맞히기", "함대를 숨기고 상대 함대를 격침"),
 "numberbomb": ("Number Bomb", "Dodge the hidden number, last one standing", "숫자 폭탄", "숨은 숫자를 피해 마지막까지 살아남기"),
 "twentyfour": ("Make 24", "Race to build 24 from four numbers", "24 만들기", "네 숫자로 24 를 먼저 만들기"),
 "tilesheep": ("Tile Match", "Clear matching triples before the tray fills", "타일 맞추기", "트레이가 차기 전에 같은 그림 셋 지우기"),
 "minerace": ("Mine Race", "Same minefield, first to clear wins", "지뢰 경주", "같은 지뢰판을 먼저 푸는 사람이 승리"),
 "sudokurace": ("Sudoku Race", "Same puzzle, first to fill it wins", "스도쿠 경주", "같은 스도쿠를 먼저 채우는 사람이 승리"),
 "race2048": ("2048 Race", "Same tiles, first to 512", "2048 경주", "같은 타일 순서로 512 를 먼저 만들기"),
 "oldmaid": ("Old Maid", "Pair up, don't be left with the joker", "도둑잡기", "짝을 맞추고 조커를 피하기"),
 "colorcards": ("Color Cards", "Match color or symbol, empty your hand", "색깔 카드", "색이나 모양을 맞춰 손패 비우기"),
 "bombcards": ("Bomb Cards", "Draw carefully, defuse or be out", "폭탄 카드", "조심히 뽑고 해체하지 못하면 탈락"),
 "liardeck": ("Liar's Deck", "Bluff the card, call the lie", "거짓말쟁이 카드", "카드를 속여 내고 거짓말을 잡기"),
 "numbertiles": ("Number Tiles", "Guess your opponents' hidden numbers", "숫자 패 추리", "상대의 숨은 숫자 패를 추리하기"),
 "hearts": ("Hearts", "Avoid hearts and the dark queen", "하트", "하트와 스페이드 퀸을 피하는 트릭 게임"),
 "bigtwo": ("Big Two", "Beat the table, empty your hand", "빅 투", "앞사람보다 센 패를 내 손패 비우기"),
 "landlord": ("Landlord", "Three players, bid and shed your cards", "땅주인 잡기", "셋이서 경매 후 손패를 먼저 비우기"),
 "holdem": ("Hold'em Poker", "Texas rules, side pots, up to 8 hands", "홀덤 포커", "텍사스 규칙, 사이드 팟, 최대 8판"),
 "snakebattle": ("Snake Duel", "Turn-based snakes, last one alive", "뱀 대결", "한 칸씩 움직이는 뱀, 마지막까지 생존"),
 "fruitmerge": ("Fruit Merge", "Drop and merge fruit, first to the big one", "과일 합치기", "과일을 떨어뜨려 합치고 큰 과일을 먼저 만들기"),
 "drawguess": ("Draw & Guess", "Pixel-draw an emoji, others pick it", "그림 맞히기", "점으로 그린 이모지를 보기에서 맞히기"),
 "truthdare": ("Truth or Dare", "Party prompts, take turns", "진실 혹은 도전", "돌아가며 질문과 미션 수행"),
 "flightchess": ("Dice Race", "Launch with a six, send rivals home", "비행기 말판", "6으로 출발해 상대 말을 돌려보내기"),
 "werewolf": ("Werewolf", "Village vs wolves, night and day", "마을 늑대", "밤과 낮, 마을 대 늑대"),
 "mahjong": ("Mahjong", "4 players, choose the rules inside", "마작", "4인, 규칙은 게임 안에서 선택"),
 "rule_guang": ("Guangdong", "", "광동식", ""),
 "rule_si": ("Sichuan", "", "사천식", ""),
 "mahjongguang": ("Tile Game (Guang)", "4 players, chow, pong, kong", "마작 광동식", "4인, 치·퐁·깡"),
 "mahjongsi": ("Tile Game (Sichuan)", "4 players, drop one suit", "마작 사천식", "4인, 한 무늬 버리기"),
 "tilerows": ("Tile Rows", "Make runs and groups, empty your rack", "타일 줄 맞추기", "런과 그룹을 만들어 먼저 비우기"),
 "propertyrace": ("Property Race", "Roll, buy land, collect rent", "땅 사기 경주", "굴려서 땅 사고 임대료 받기"),
 "heroduel": ("Hero Duel", "Strike, dodge and heal cards", "영웅 결투", "공격·회피·회복 카드 대결"),
}
EXTRA = {
 "values": '''    <string name="nm_enemy">Enemy waters</string>
    <string name="nm_fleet">Your fleet</string>
    <string-array name="nm_truths">
        <item>What is the most embarrassing thing you have done this year?</item>
        <item>Who in this group would you trust with a secret?</item>
        <item>What is a habit of yours that you are a little ashamed of?</item>
        <item>What was your biggest fear as a child?</item>
        <item>What is the best lie you ever told?</item>
        <item>Which app do you use too much?</item>
        <item>What is a talent nobody here knows you have?</item>
        <item>What is the silliest thing you are afraid of?</item>
        <item>When did you last cry, and why?</item>
        <item>What is your most useless skill?</item>
        <item>If you could swap lives with someone here for a day, who and why?</item>
        <item>What is a rule you secretly like to break?</item>
    </string-array>
    <string-array name="nm_dares">
        <item>Do your best impression of someone in the group.</item>
        <item>Sing the chorus of any song out loud.</item>
        <item>Speak only in questions until your next turn.</item>
        <item>Do ten jumping jacks.</item>
        <item>Say the alphabet backwards as fast as you can.</item>
        <item>Tell a joke and keep a straight face.</item>
        <item>Walk like a penguin to the other side of the room and back.</item>
        <item>Let the group pick a funny pose and hold it for ten seconds.</item>
        <item>Speak in a whisper until your next turn.</item>
        <item>Name five things in the room in five seconds.</item>
        <item>Compliment everyone here in one sentence each.</item>
        <item>Draw a portrait of someone in the group with your eyes closed.</item>
    </string-array>
''',
 "values-ko": '''    <string name="nm_enemy">상대 바다</string>
    <string name="nm_fleet">내 함대</string>
    <string-array name="nm_truths">
        <item>올해 가장 창피했던 일은 무엇인가요?</item>
        <item>이 중에서 비밀을 맡길 수 있는 사람은 누구인가요?</item>
        <item>스스로 조금 부끄러운 습관이 있다면?</item>
        <item>어렸을 때 가장 무서웠던 것은?</item>
        <item>지금까지 한 거짓말 중 가장 잘 먹힌 것은?</item>
        <item>너무 많이 쓰는 앱은 무엇인가요?</item>
        <item>여기 아무도 모르는 나만의 재능은?</item>
        <item>가장 시시한데 무서워하는 것은?</item>
        <item>마지막으로 운 게 언제이고 왜였나요?</item>
        <item>가장 쓸모없는 특기는?</item>
        <item>하루 동안 여기 있는 누구와 삶을 바꾸고 싶나요? 이유는?</item>
        <item>몰래 어기는 걸 좋아하는 규칙이 있다면?</item>
    </string-array>
    <string-array name="nm_dares">
        <item>모임 속 누군가의 흉내를 최대한 비슷하게 내 보세요.</item>
        <item>아무 노래나 후렴을 소리 내어 불러 보세요.</item>
        <item>다음 차례까지 질문으로만 말하세요.</item>
        <item>팔 벌려 뛰기를 열 번 하세요.</item>
        <item>가나다라를 거꾸로 최대한 빠르게 말해 보세요.</item>
        <item>농담을 하고 표정 하나 바꾸지 마세요.</item>
        <item>펭귄처럼 걸어서 방 반대편까지 갔다 오세요.</item>
        <item>모두가 정한 우스꽝스러운 자세를 10초간 유지하세요.</item>
        <item>다음 차례까지 속삭이며 말하세요.</item>
        <item>5초 안에 방 안의 물건 다섯 개를 말해 보세요.</item>
        <item>여기 있는 모두에게 한 문장씩 칭찬하세요.</item>
        <item>눈을 감고 모임 속 한 명의 얼굴을 그려 보세요.</item>
    </string-array>
''',
}
def esc(s): return s.replace("&", "&amp;").replace("'", "\\'")
res = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
for folder, (ti, si) in (("values", (0, 1)), ("values-ko", (2, 3))):
    out = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for k, v in G.items():
        out.append('    <string name="ng_%s">%s</string>' % (k, esc(v[ti])))
        out.append('    <string name="ng_%s_sub">%s</string>' % (k, esc(v[si])))
    out.append(EXTRA[folder].rstrip("\n"))
    out.append("</resources>")
    with io.open(os.path.join(res, folder, "strings_nest_games.xml"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(out) + "\n")
