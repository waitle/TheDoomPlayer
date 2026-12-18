# 개인정보처리방침

**마법의 소라고동 (Magic Conch)** · 앱 ID `cc.notepads.magicconch`
시행일: 2026년 11월 25일

[English version below](#privacy-policy-english)

## 1. 요약

- 이 앱은 **회원 가입이 없고, 개발자 서버로 개인정보를 보내지 않습니다.**
- 위치, 대화, 일지, 물품, 의료 카드 같은 기록은 **휴대폰 안에만 저장**됩니다.
- 광고, 분석, 추적 도구, 오류 보고 도구를 쓰지 않습니다.
- 인터넷은 사용자가 지도·AI 모델·자료를 받거나 라디오를 쓸 때만 씁니다.

## 2. 기기 안에서만 처리하는 정보

아래 정보는 기능을 위해 휴대폰 안에서만 처리하고 저장합니다. 개발자는 이 정보를 받지 않고 볼 수도 없습니다.

| 정보 | 쓰는 곳 |
|---|---|
| 위치(GPS) | 지도의 내 위치, 경로 기록, 일출·일몰, 비콘, 내 위치 알리기 |
| AI 대화, 일지, 생존 물품, 의료 카드, 체크리스트, 저장한 장소·경로 | 각 기능의 기록과 AI 답의 근거 |
| 카메라 영상 | 모스 수신기, 심박 측정, 사진 첨부, 물품 이름·기한 읽기. 모스 수신기와 심박 측정은 영상을 저장하지 않습니다 |
| 마이크 음성 | 무전기, 메신저 음성 메모, AI 음성 입력 |
| 기압·나침반 등 센서 값 | 기압계·강우 예측, 나침반, 높이 추정 |
| 내 자료 폴더의 파일 | 사용자가 고른 폴더의 글을 AI 근거로 쓰기 |

- AI 모델은 휴대폰 안에서 돌아가며, 질문과 답이 밖으로 나가지 않습니다.
- 물품 포장 사진은 휴대폰에서 읽고, 앱에서 촬영한 임시 파일은 인식 후 지웁니다. 촬영 화면에서 자동 저장을 선택하면 조건을 충족한 새 품목의 이름·분류·수량·기한이 즉시 기록됩니다. 저장 후 되돌릴 수 있습니다.
- 앱은 안드로이드 자동 백업을 쓰지 않습니다. 앱을 삭제하면 기록이 모두 지워집니다.
- 사용자가 직접 만든 백업 파일은 사용자가 고른 곳에 저장됩니다.

도보 생존 경로는 기기에 저장된 보행 기록에서 이동 속도를 추정합니다. 저장한 계획과 적용한 일행·짐 설정은 기기에 보관합니다. 사용자가 내보내거나 공유하는 .mcjourney 파일에는 출발지와 목적지, 경유지 이름과 좌표, 경로, 일정, 인원과 예상 물자량이 포함됩니다. 파일 자체에는 암호가 없습니다. 내보낸 파일은 앱을 지워도 남을 수 있습니다. 비공개 대화에서 동선 전송을 선택하면 선택한 경로를 간추려 보냅니다.

## 3. 근처 기기와 주고받는 정보

메신저, 무전기, 비콘, 일행 레이더, 기기 간 전송, 위성(남는 휴대폰) 기능은 인터넷 없이 블루투스·Wi-Fi Direct·UWB로 **근처 기기와 직접** 정보를 주고받습니다. 개발자 서버를 거치지 않습니다.

| 기능 | 보내는 정보 | 받는 사람 |
|---|---|---|
| 메신저 | 메시지, 사진, 음성 메모, 사용자가 고른 장소 | 대화 상대(중간 기기는 암호화된 내용을 전달만 함) |
| 무전기 | 음성, 기기 이름 | 같은 채널 코드를 가진 사람 |
| 비콘 | 비콘 이름, 상태(무사·SOS), 위치, 배터리 | **근처의 이 앱 사용자 누구나** |
| 메신저 공개 채널·SOS | 메시지 | **채널 이름을 아는 누구나** |
| 일행 레이더 | 위치, 신호 세기 측정값 | 요청을 수락한 친구 |
| 기기 간 전송, 앱 나눠 주기 | AI 모델·지도 파일, 설치 파일 | 사용자가 연결한 기기 |
| 지도 자동 동기화 | 재연결 시 기본 목록의 지도 및 길찾기 파일 | 양쪽에서 자동 동기화를 허용한 상대 |
| 가족·일행 약속 | 선택한 집결지, 경로, 메모, 역할과 물품, 저장 확인 | 선택한 비공개 대화방 |
| 일행 상황판 | 안부, 배터리, 통행 제한 등 작성한 내용과 선택한 위치 | 비공개 대화방의 구성원 |
| 일행 종합 현황 | 사용자가 고른 식수·식량의 이름, 수량, 단위, 기한, 하루 소모량과 선택한 위치 | 선택한 비공개 대화방의 구성원 |
| 위성(남는 휴대폰) | 카메라 실시간 보기, 소리·진동·움직임 감지, 기기 상태, 암호화된 백업 | 사용자가 주인으로 등록한 기기 |

비콘과 공개 채널·SOS에 담은 정보는 근처의 모르는 사람도 받을 수 있으니, 원하지 않는 정보는 넣지 마세요.

공동 재고는 구성원별 최신 공유 목록을 합산합니다. 이전 상황판 기록은 게시 후 최대 72시간 남습니다. 기기 진단은 후면 카메라 검사 시 프레임 수신 여부만 확인하고 이미지를 저장하지 않습니다.

## 4. 인터넷으로 연결하는 곳

사용자가 해당 기능을 쓸 때만 연결합니다. 이때 상대 서버에는 일반적인 접속 정보(IP 주소, 접속 시각, 요청한 파일)가 남을 수 있습니다.

| 연결하는 곳 | 언제 | 보내는 정보 |
|---|---|---|
| `doomplayer.devset.uk` (개발자가 운영하는 파일 서버) | 지도, 약 정보, 도감, 대피소·AED 위치, 자료 팩 받기 | 요청한 파일 이름 |
| `huggingface.co` | AI 모델 받기 | 요청한 모델 파일 이름 |
| `radio-browser.info` | 라디오 방송국 검색 | 검색어, 고른 국가 |
| 라디오 방송국 서버 | 라디오 재생 | 재생 요청 |
| 사용자가 입력한 주소 | 자료 팩을 URL로 받기 | 요청한 파일 이름 |

개발자가 운영하는 파일 서버는 접속 기록을 서버 운영과 보안 외의 목적으로 쓰지 않으며, 사용자를 식별하거나 다른 정보와 결합하지 않습니다.

## 5. 다른 회사의 서비스

- **Google Play 서비스(Nearby Connections)**: 무전기의 품질 우선 모드는 근처 기기를 찾고 연결하는 데 Google Play 서비스를 씁니다. 이 부분은 [Google 개인정보처리방침](https://policies.google.com/privacy)을 따릅니다.
- **기기의 음성 인식 서비스**: AI 음성 입력은 휴대폰에 설치된 음성 인식 서비스를 씁니다. 앱은 기기 내 인식을 먼저 요청하지만, 기기 설정에 따라 그 서비스가 음성을 자기 서버로 보낼 수 있습니다.
- **공유**: 내 위치 알리기, 기록 공유 등은 사용자가 고른 앱(문자, 메신저 등)으로 넘깁니다. 넘긴 뒤에는 그 앱의 방침을 따릅니다.

## 6. 권한

| 권한 | 이유 |
|---|---|
| 위치 | 내 위치, 경로 기록, 비콘, 근처 기기 찾기(Android 11 이하) |
| 근처 기기(블루투스·Wi-Fi·UWB) | 메신저, 무전기, 비콘, 일행 레이더, 기기 간 전송 |
| 카메라 | 모스 수신기, 심박 측정, 손전등, 사진 첨부, 물품 포장 읽기, QR |
| 마이크 | 무전기, 음성 메모, 음성 입력 |
| 알림 | 구조 신호·경로 기록 진행, 물품 알림, 새 메시지 |
| 정확한 알람, 부팅 후 실행 | 타이머, 물품 점검 알림 |

권한은 해당 기능을 처음 쓸 때 요청하며, 거부해도 나머지 기능은 쓸 수 있습니다.

## 7. 보관과 삭제

- 기기 안의 기록은 사용자가 지우거나 앱을 삭제할 때까지 보관됩니다.
- 앱 안에서 항목별로 지울 수 있고, 앱을 삭제하면 모두 지워집니다.
- 개발자는 사용자의 기록을 갖고 있지 않으므로 대신 지우거나 돌려드릴 수 없습니다.

## 8. 아동

이 앱은 아동을 대상으로 하지 않으며, 아동의 개인정보를 따로 수집하지 않습니다.

## 9. 문의와 변경

- 문의: [GitHub 이슈](https://github.com/waitle/TheDoomPlayer/issues)
- 이 방침이 바뀌면 이 페이지에 시행일과 함께 올립니다.

---

# Privacy Policy (English)

**Magic Conch** · App ID `cc.notepads.magicconch`
Effective: November 25, 2026

## Summary

- The app has **no accounts and sends no personal data to the developer's servers.**
- Your location, chats, diary, supplies, medical card and other records are **stored only on your phone.**
- No ads, analytics, tracking or crash-reporting tools are used.
- The internet is used only when you download maps, AI models or data packs, or use the radio.

## Data processed on your device only

Location, AI conversations, diary, supplies, medical card, checklists, saved places and tracks, camera frames (Morse receiver and heart rate do not save video), microphone audio (walkie-talkie, voice memos, voice input), sensor readings, and files in a folder you choose. The AI model runs on the phone; questions and answers never leave it. Android auto backup is off, so uninstalling the app deletes everything.

The app reads supply labels on your phone and removes temporary camera photos after recognition. If you enable automatic saving for the scan, eligible new items are added with their names, categories, quantities and expiry dates. You can undo the import.

The walking planner estimates pace from saved tracks on the device. Saved plans and applied group and packing settings stay on the device. If you export or share a .mcjourney file, it includes start, destination and stop names and coordinates, routes, schedules, party size and supply estimates. The file is unencrypted and exported copies may remain after uninstalling the app. Sending a path in a private conversation shares a simplified version of the selected path.

## Data shared with nearby devices

Team overview shares only the food and water entries you select, including names, quantities, units, expiry dates, daily rates and an optional location, with the selected private room. Totals use the latest list per person. Earlier board records can remain for up to 72 hours. Device diagnostics checks for a camera frame without storing the image.

If both devices approve map sync, they exchange missing catalogue maps and routing files when they reconnect. Turn this off for a peer in Device Transfer. Sharing a family plan sends meeting points, the saved route, notes and assignments to a private conversation. Saving a received plan sends a confirmation. Check-ins include battery information and an optional location. Nearby devices can exchange walking offsets, height differences and distance readings during an accepted ranging session.

Messenger, walkie-talkie, beacon, group radar, device transfer and the satellite (spare phone) feature talk **directly to nearby devices** over Bluetooth, Wi-Fi Direct and UWB, never through the developer's servers. **Beacons (name, status, location, battery) and public or SOS channels can be received by anyone nearby using the app.** Do not put anything there you do not want strangers to see.

## Internet connections

Made only when you use the feature. The server you connect to may log ordinary access data (IP address, time, requested file).

- `doomplayer.devset.uk` (the developer's file server): maps, drug info, field guide, shelter and AED locations, data packs.
- `huggingface.co`: AI model downloads.
- `radio-browser.info`: radio station search (your search terms and chosen country are sent).
- Radio station servers, and any URL you enter yourself for a data pack.

The developer's file server uses access logs only to run and secure the server and does not identify users or combine logs with other data.

## Third-party services

- **Google Play services (Nearby Connections)** for the walkie-talkie's quality mode, under [Google's Privacy Policy](https://policies.google.com/privacy).
- **Your device's speech recognition service** for AI voice input. The app asks for on-device recognition first, but depending on your settings the service may send audio to its provider.
- **Sharing** hands content to the app you pick, which then applies its own policy.

## Permissions, retention and deletion

Permissions (location, nearby devices, camera, microphone, notifications, exact alarms) are asked for when you first use the related feature, and the rest of the app works if you decline. Records stay on your phone until you delete them or uninstall the app. The developer holds none of your records, so cannot delete or return them for you.

## Children

The app is not directed at children and does not knowingly collect children's data.

## Contact and changes

Contact: [GitHub issues](https://github.com/waitle/TheDoomPlayer/issues). Changes to this policy will be posted on this page with a new effective date.
