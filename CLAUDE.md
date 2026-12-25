# InvCaptive (불편한 동거) — Paper 26.x 포팅

참여자가 선택한 그룹 안에서 인벤토리 41칸을 공유하고, 블록을 파괴하면 칸이 열리는 플러그인. 그룹별 아이템·잠금·봉인·블록 기록은 독립적이다.
noonmaru/inv-captive 0.2.0 원작 → HKM7531/InvCaptive-Remastered 2차 수정본 → 이 추가 수정본. GPL-3.0과 기존 기여를 유지한다.

## 현재 동작에서 반드시 유지할 사항
- `/invcaptive`는 그룹 선택 창만 연다. 미참여자는 일반 개인 인벤토리로 플레이하며, 명령 반복으로 초기화하지 않는다.
- 그룹 최초 참여만 새 게임을 시작한다. 재참여·일시 중지 해제는 기존 진행을 유지한다.
- 초기화는 OP의 `/invcaptive reset [그룹]` → 같은 발신자의 `reset confirm [그룹]`으로만 수행한다. 30초 만료, 대상 그룹·revision 일치 필요.
- 이름별 참여 가능 명단과 실제 UUID 참여 상태는 별개다. 등록만으로 참여시키지 않는다. 1인 그룹도 지원한다.
- 새 그룹의 해제 블록 배정은 그룹별로 독립 추첨하고 `groups/<그룹>/slot-blocks.yml`에 41칸 전체를 저장한다(`1.0.2`). 실제 해제와 `/inv list` 모두 `game.slotBlocks`를 사용한다. 예전 배정표가 없는 기존 그룹은 서버 공통 시드 표를 보존해 이전한다. 재시작·재참여·reset은 배정을 다시 뽑지 않는다.
- 사망 페널티 기본값은 켜짐(`death-penalty: true`), 난이도는 Hard(`death-penalty-difficulty: hard`)다. 설정이 없을 때 파일에 기본값을 기록하며 기존 명시 값은 유지한다.
- 참여 전에 개인 인벤토리를 백업하고, 그룹 전환 중에도 유지한다. 탈퇴·일시 중지 시 원본 개인 인벤토리를 복원한다.
- 이벤트·봉인 조건·공지·관리 화면·콜백에 대상 그룹을 명시적으로 전달한다. 다른 그룹이나 미참여자에게 상태를 적용하지 않는다.
- 장벽 잠금·봉인 해제 성공 알림은 `[그룹 ID]`를 붙여 접속 중인 모든 플레이어에게 보낸다(`1.0.2`). 상태 변경과 폭죽 효과는 대상 그룹에만 적용한다. 사망 시 봉인 안내는 기존처럼 그룹원에게만 보낸다.
- 인벤토리 창 내부 F키는 `InventoryClickEvent`의 `ClickType.SWAP_OFFHAND`이며 `hotbarButton`은 -1이다. 보조 손 40번 칸을 명시적으로 검사해 잠금·봉인이 핫바·빈 칸·상자로 옮겨지지 않게 한다. 창 외부 F키는 `PlayerSwapHandItemsEvent`로 별도 검사한다.
- 인벤토리를 바꾸는 일반 플레이 이벤트는 `InventoryTransactions`에서 그룹별 편집자를 먼저 확보한다. 취소된 드롭의 서버 롤백이 끝나기 전에는 해당 플레이어를 pull/push에서 제외하고 다음 틱에 다시 맞춘다.
- 그룹 변경·퇴장·사망·정상 종료 시 미반영 변경과 커서·제작 칸을 먼저 정리한다. 공유 아이템이 개인 인벤토리 백업에 섞이거나 커서에 남아 유실되지 않도록 한다.

## 빌드 / 환경
- 서버 Paper 26.2 (26.3에서도 로드되도록 `api-version: '26.2'`, `paper-api:26.2.build.+`로 컴파일)
- JDK 25, Kotlin 2.3.0 (jvmTarget 25), Gradle wrapper 9.1.0
- 빌드: `.\gradlew.bat build` (Windows PowerShell) → `build/libs/InvCaptive.jar` 를 서버 `plugins/`에 넣음
- Kotlin stdlib는 jar에 포함. NMS/ProtocolLib/외부 라이브러리 의존성 없음
- `src/test/kotlin`의 JUnit/MockBukkit 테스트 55개로 그룹 격리·독립 배정, 개인 인벤토리 복원, 저장 재로드, 레거시 이전, 초기화 확인, 컨테이너 동시 조작과 F키 잠금 우회를 검증한다. 컨테이너 테스트는 실제 이벤트 디스패치 후 허용된 동작만 서버 후속 처리를 모사한다. 실제 Minecraft 클라이언트/Paper 엔진 테스트가 아니며 `player.dat` 쓰기는 대체한다. 실제 서버 수동 검사는 README에 기록한다.

## 릴리스
- 추가 수정본의 플러그인 버전은 Minecraft/Paper 버전과 독립적으로 `1.0.0`부터 시작한다. 업데이트 확인 및 자동 다운로드는 `hanjj753/InvCaptive-Remastered`만 사용한다. 원작·기반 수정본 링크는 출처 표기용으로 남긴다.
- 이 저장소에서 릴리스를 게시(태그 예: `v1.0.0`)하면 `.github/workflows/release.yml`이 태그에서 v를 뺀 버전(`-Pversion`)으로 빌드해 같은 저장소의 릴리스에 `InvCaptive.jar`를 첨부한다. `gradle.properties`의 `version`은 로컬 빌드용 기본값이다.
- 시작 시 `UpdateChecker`가 이 저장소의 GitHub 릴리스(사전 릴리스 포함) 중 가장 높은 태그와 jar 버전을 비교해 새 버전을 알린다(이후 1시간 간격). `auto-update`(기본 켜짐)이면 SHA-256 확인 후 `plugins/update/`에 저장하고 다음 재시작 때 Paper가 교체한다. asset 이름은 `InvCaptive.jar` 고정, 태그는 `v숫자.숫자.숫자[-a숫자]` 형식이다. 최초 1.0.0 전환은 JAR를 직접 교체한다.

## 구조 (`src/main/kotlin/com/github/monun/invcaptive/plugin/`)
- `InvCaptivePlugin.kt`: 이벤트(클릭/드롭/상호작용/아이템 생성/손 바꾸기 방벽 보호, 블록 파괴, 사망), 명령어, 대화상자(Dialog) 목록, 제외 목록 파일 처리
- `InventoryGroups.kt`: 그룹별 인벤토리/블록 기록/슬롯 배정표, 실제 참여, 개인 인벤토리 백업·복원, 레거시 이전과 저장
- `InventoryTransactions.kt`: 그룹별 동시 변경 사전 차단, 다음 틱 롤백 재동기화, 창 닫기·사망·토템 소비 경계 처리 (`1.0.1`)
- `GroupRoster.kt`: 그룹 ID와 이름별 참여 가능 명단 (빈 명단은 공개 그룹)
- `GroupCommands.kt`: 선택 창, join/solo/leave/group/reset/stop 명령과 관리자 대상 선택
- `ResetConfirmations.kt`: 발신자·그룹·revision·30초 만료를 검증하는 일회성 확인
- `SharedInventory.kt`: 그룹별 인스턴스. 일반 조작 중에는 허용된 편집자만 pull하고 참여자에게 push. 스냅샷 충돌 처리는 이벤트 없는 외부 변경의 보조 수단이며 커서·월드 이동을 복구하지 못한다. start는 재개, captive는 최초 시작/확인된 초기화, stop은 진행 보존 일시 중지
- `BlockLog.kt`: 그룹별 인스턴스. 파괴한 블록과 칸 해제 기록
- `BlockNames.kt`: 한국어 이름 표(정렬·벽 블록 표시용). `displayName()`은 벽 블록(번역 키가 일반 블록과 같은 경우)에 고정 한국어 이름을 씀
- `resources/ko_kr_blocks.properties`: 한국어 블록 이름 1,276개 (`block.minecraft.<id>=이름`). 사용자가 준 `minecraft_blocks_ko_with_ids_26.txt`의 ID와 일치하도록 맞춤
- `resources/plugin.yml`: 명령어 `invcaptive`(별칭 `inv`), `q`. 권한 `invcaptive.command`(OP), `invcaptive.blocks`(모두)

## 규칙(콘셉트)
- 슬롯 0~35 일반, 36~39 방어구(신발→투구), 40 보조 손. 그룹 최초 시작/확인된 reset만 전체를 장벽으로 채우고 핫바 첫 칸만 비운다.
- 새 그룹마다 후보 블록을 독립적으로 섞어 앞에서부터 41개를 슬롯 0..40에 대응하고 저장한다. `config.yml` 시드는 기존 그룹 배정의 최초 이전에만 사용한다. 해당 그룹에 배정된 블록을 부수면 그 칸이 방벽일 때만 "새로운 인벤토리"(황금 사과)로 해제 + 폭죽 + 공지
- 사망 시 방벽 제외 전체를 사망 위치에 드롭 (keepInventory, drops 재구성)
- 해제 조건은 **파괴**이지 획득이 아님 → 서바이벌에서 파괴 가능한 블록은 제외하지 않음

## 명령어
| 명령어 | 권한 | 설명 |
|---|---|---|
| `/invcaptive` (`/inv`) | play | 그룹 선택. 초기화하지 않음 |
| `/invcaptive join <그룹>`, `solo`, `leave` | play | 참여/1인 그룹/개인 인벤토리 복원 |
| `/invcaptive group set <그룹> <이름...>` | command | 이름별 참여 가능 명단. create/open/list/select도 지원 |
| `/invcaptive reset [그룹]`, `reset confirm [그룹]` | command | 30초 확인 후 대상 그룹만 초기화 |
| `/invcaptive blocks [broken\|unbroken\|all] [페이지] [검색어]`, `/q ...` | blocks | 블록 목록 (Dialog, 20개/페이지, 범위 토글·번호(5개)·처음/이전/다음/끝·검색 입력칸과 검색/검색 해제 버튼, 콘솔은 채팅). 안 캔 블록 = 슬롯 후보 중 미파괴. 범위·숫자가 아닌 인자는 검색어(한국어/영문 이름 부분 일치) |
| `/invcaptive list` | command | 칸별 해제 블록 + 봉인된 칸의 해제 조건(클릭하면 봉인 해제). 이름 클릭 = 그 블록을 파괴한 것으로 처리해 칸 해제 |
| `/invcaptive excluded` | blocks | 제외 블록(사유 없이 쉼표로 한 줄) |
| `/invcaptive exclude [list|add|remove <블록>]` | command | `excluded-blocks.txt` 편집(재시작 후 적용) |
| `/invcaptive deathpenalty [on\|off]` | command | 사망 페널티 토글(인자 없으면 반전, `config.yml`의 `death-penalty`, 기본 켜짐). 켜면 사망 시 핫바 1번 제외 잠기지 않은 칸 하나를 '봉인된 인벤토리'(structure_void, Lore에 사망 메시지·사망 시각과 해제 조건)로 봉인. 조건은 `SealCondition.kt`(아이템 획득 obtain:/보스 처치 kill:/안 캔 블록 파괴 break:, Lore는 `??? 파괴`로 가림), 획득은 0.5초마다 확인, 해제 시 황금 사과 + 폭죽(방벽 해제와 동일). 난이도 `/invcaptive deathpenalty difficulty normal|hard|extreme`(`death-penalty-difficulty`, 기본 hard): normal=봉인 수가 열린 칸의 절반 미만, hard=제한 없음, extreme=캔 블록 중 칸 해제에 안 쓰인 블록도 파괴 조건에 포함 |
| `/invcaptive stop [그룹]` | command | 진행 보존 일시 중지, 개인 인벤토리 복원. 재참여로 재개 |

칸 표기: 핫바 `0-1`~`0-9`, 인벤토리 `행-열`(1행 1열=`1-1`), 방어구는 이름(신발/레깅스/흉갑/투구/보조 손).

## 데이터 파일 (`plugins/InvCaptive/`)
- `config.yml`(이전 버전 배정 복원용 시드·사망 페널티), `groups.yml`(명단/실제 참여), `personal-inventories.yml`(참여 전 개인 인벤토리), `groups/<그룹>/inventory.yml`, `groups/<그룹>/broken-blocks.yml`, `groups/<그룹>/slot-blocks.yml`
- 기존 단일 inventory.yml/broken-blocks.yml은 최초 업그레이드 때 legacy 그룹으로 이전하고 원본을 보존한다. 데이터 파일은 원자적 교체로 저장한다.
- `excluded-blocks.txt`: 처음 실행 시 내장 제외 목록(`BUILTIN_EXCLUDED`)으로 생성. 한 줄에 Material 이름 하나(또는 쉼표), `#` 주석. 이후 이 파일이 기준. 파일을 지우면 내장 기본값으로 재생성. **내장 목록을 코드에서 바꿔도 이미 만들어진 파일에는 반영되지 않음**

## 제외 블록 (내장 26개)
- 경도 -1: BEDROCK, BARRIER, LIGHT, MOVING_PISTON, COMMAND_BLOCK, REPEATING_COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, STRUCTURE_BLOCK, JIGSAW, TEST_BLOCK, TEST_INSTANCE_BLOCK, END_PORTAL, END_PORTAL_FRAME, END_GATEWAY, NETHER_PORTAL (minecraft-data 26.1의 경도 -1 목록 15개와 일치)
- 선택해서 부술 수 없음: WATER, LAVA, BUBBLE_COLUMN, STRUCTURE_VOID (근거 약함, 데이터상 경도는 0~100)
- 서바이벌에서 마주치지 않음: PETRIFIED_OAK_SLAB, PLAYER_HEAD, PLAYER_WALL_HEAD
- 공기 종류: AIR, CAVE_AIR, VOID_AIR
- 하나뿐인 특수 블록: DRAGON_EGG (서버에 이미 `excluded-blocks.txt`가 있으면 `/invcaptive exclude add dragon_egg` 후 재시작)
- REINFORCED_DEEPSLATE는 경도 55로 부술 수 있어 제외하지 않음 (서버에 예전 `excluded-blocks.txt`가 있으면 그 줄을 지울 것)
- 제외 목록 변경은 새 그룹 배정과 새 봉인 조건 후보에 적용한다. 저장된 배정표와 reset 시 기존 배정은 유지한다. 예전 버전의 배정표를 처음 이전하기 전에는 시드·제외 목록을 유지한다.

## 알려진 사항 / 겪은 문제
- Paper Dialog: `DialogBase.pause(false)` 필수 (기본이 일시정지인데 afterAction NONE과 충돌해 `IllegalArgumentException`)
- Adventure `ClickEvent`는 제네릭 → 반환 타입은 `ClickEvent<*>`
- 벽 블록(플레이어 벽 머리 등)의 번역 키는 일반 블록과 같음 → `BlockNames.displayName` 사용
- 채팅 줄은 서버가 지우거나 수정할 수 없어 "페이지 넘기면 교체"는 Dialog로 구현. Dialog 본문은 가운데 정렬(옵션 없음)
- 채팅/대화상자의 클릭은 왼쪽 클릭만 구분됨 (휠 클릭 판별은 인벤토리 GUI에서만 가능)
- 사용자 취향: 컴파일 실패 가능성/빌드 안내 같은 안내문은 출력하지 말 것 (오류가 나면 사용자가 `e:` 줄을 보내 줌)

## 남은 결정 / 할 일
1. 변경 후 빌드와 자동 테스트를 실행하고, 그룹 선택 Dialog는 실제 서버에서도 확인한다.
2. 물·용암·거품 기둥·구조 공백을 제외 목록에 계속 둘지
3. "명령어로만 얻는 블록"(싹 틔우는 자수정, 몬스터 생성기, 시련 생성기, 금고, 벌레 먹은 돌류, 경작지, 개구리알, 후렴초, 스컬크 비명체 등)을 제외할지 — 현재는 후보에 포함
4. `stop`은 진행도 보존 및 개인 인벤토리 복원으로 확정. 임의 초기화로 바꾸지 않는다.
5. 인게임 확인: 번호 버튼 레이아웃(페이지가 5개 미만일 때 버튼 줄), `/q` 탭 완성, `list` 클릭 해제
6. GitHub 저장소 만들기: `.gitignore`(build/, .gradle/, .kotlin/), `LICENSE`(GPL-3) 포함, `gradlew.bat`와 `gradle/wrapper/`는 커밋
