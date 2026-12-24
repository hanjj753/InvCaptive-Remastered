# InvCaptive (불편한 동거) — 그룹 선택·초기화 보호 추가 수정본

선택한 그룹 안에서 인벤토리 41칸을 공유하고, 정해진 블록을 파괴하면서 잠긴 칸을 해제하는 Paper 플러그인입니다. 아이템, 칸 잠금·봉인, 블록 파괴 및 칸 해제 기록은 그룹별로 독립적입니다.

이 저장소는 **noonmaru의 원작을 2차 수정한 버전을 바탕으로 다시 수정한 추가 수정본**입니다.

- 원작: [noonmaru/inv-captive](https://github.com/noonmaru/inv-captive) 0.2.0
- 기반 2차 수정본: [HKM7531/InvCaptive-Remastered](https://github.com/HKM7531/InvCaptive-Remastered) — Bukkit/Paper API 포팅 및 기능 확장
- 이 추가 수정본: [hanjj753/InvCaptive-Remastered](https://github.com/hanjj753/InvCaptive-Remastered) — 그룹 선택·이름별 등록·1인 그룹, 초기화 확인, 개인 인벤토리 복원, 그룹별 저장·복원

원작과 기반 수정본의 기여 및 GPL-3.0 라이선스를 유지합니다. [LICENSE](LICENSE)를 참고하세요.

## 설치와 빌드

JDK 25와 Paper 26.2 이상(26.3 대상)이 필요합니다. Kotlin 2.3.0, Gradle Wrapper 9.1.0을 사용하며 Kotlin 표준 라이브러리는 JAR에 포함됩니다.

```powershell
.\gradlew.bat build
```

결과물은 `build/libs/InvCaptive.jar`입니다. 서버를 정상 종료하고 `plugins/`에 넣은 뒤 재시작합니다. 기존 `plugins/InvCaptive/` 데이터 폴더를 유지하세요.

## 버전과 업데이트

이 추가 수정본은 **플러그인 버전 `1.0.0`부터 새로 시작**합니다. Minecraft/Paper 버전과는 별개이며, 이후 수정은 `1.0.1`, 기능 추가는 `1.1.0`, 큰 호환성 변경은 `2.0.0`처럼 올립니다. 사전 릴리스는 `1.1.0-a1`, `1.1.0-a2` 형식을 사용합니다.

업데이트 알림과 자동 다운로드는 **[hanjj753/InvCaptive-Remastered의 Releases](https://github.com/hanjj753/InvCaptive-Remastered/releases)만** 확인합니다. 원작·기반 수정본의 릴리스를 업데이트 대상으로 사용하지 않습니다. 최초 `1.0.0` JAR는 직접 교체하고, 이후 이 저장소에 게시한 새 버전을 확인합니다.

이 저장소에 `v1.0.0` 같은 태그로 GitHub Release를 게시하면 Actions가 태그의 `v`를 뺀 버전으로 빌드하고, 해당 릴리스에 `InvCaptive.jar`를 첨부합니다. 태그와 릴리스가 없는 소스 push만으로는 업데이트되지 않습니다.

기존에 업데이트 알림을 꺼 두었다면 서버 `config.yml`에서 다시 켭니다. 아래는 알림만 받는 설정이며, 자동 다운로드까지 원하면 `auto-update`를 `true`로 지정하세요. 다운로드된 파일은 다음 서버 재시작 때 적용됩니다.

```yaml
update-check: true
auto-update: false
```

## 참여와 그룹 선택

**참여 전에는 개인 인벤토리로 일반 플레이를 합니다.** `/invcaptive` 또는 `/inv`를 입력하면 그룹 선택 창이 열립니다. 창을 닫거나 명령을 반복하는 것만으로 인벤토리가 바뀌거나 초기화되지 않습니다.

- 등록된 공유 그룹을 선택하거나 `1인 그룹으로 플레이`를 선택합니다.
- 처음 시작하는 그룹만 핫바 첫 칸을 제외한 나머지 40칸이 장벽으로 잠깁니다.
- 진행 중이거나 일시 중지된 그룹을 선택하면 저장된 진행도를 이어갑니다.
- 다른 그룹과 미참여 플레이어의 인벤토리·칸 해제·사망 페널티는 서로 영향을 주지 않습니다.
- `/invcaptive leave` 또는 선택 창의 참여 종료 버튼을 누르면 **참여 전 개인 인벤토리**를 복원합니다. 게임 중 얻은 공유 아이템은 그룹에 남습니다.
- 그룹 전환, 서버 재시작, 재접속에도 개인 인벤토리 백업과 그룹 진행도를 유지합니다.

### 플레이어 이름으로 등록

관리자(OP)가 실제 마인크래프트 플레이어 이름으로 설정합니다. 이름과 그룹 ID는 대소문자를 구분하지 않으며, 오프라인 플레이어도 미리 등록할 수 있습니다.

```text
/invcaptive group set team12 Player1 Player2
/invcaptive group set team456 Player4 Player5 Player6
```

Player1·Player2는 선택 창에서 `team12`를, Player4·Player5·Player6은 `team456`을 선택할 수 있습니다. Player3가 참여하지 않으면 일반 개인 인벤토리로 플레이합니다. 혼자 칸 해제 게임을 하려면 1인 그룹을 선택하거나 다음처럼 이름 하나를 등록합니다.

```text
/invcaptive group set team3 Player3
```

한 플레이어를 여러 그룹의 참여 가능 명단에 등록할 수 있지만 실제 참여 그룹은 한 번에 하나입니다. `group set`은 명단을 교체하며 게임을 초기화하거나 등록된 사람을 강제로 참여시키지 않습니다. 명단에서 제외된 기존 참여자는 참여가 해제되고 개인 인벤토리를 복원합니다.

공개 그룹은 `/invcaptive group create friends`로 생성합니다. 기존 그룹을 공개하려면 `group open friends`를 사용합니다. `solo-` 접두사와 `legacy`는 내부 저장용으로 예약되어 있습니다.

## 초기화 보호

**`/invcaptive`는 초기화하지 않습니다.** 관리자만 다음 두 단계로 초기화할 수 있습니다.

```text
/invcaptive reset team12
/invcaptive reset confirm team12
```

첫 명령은 경고와 확인 안내만 표시합니다. **같은 관리자가 같은 그룹에 대해 30초 안에 확인**해야 공유 아이템, 칸 잠금·봉인, 블록 기록을 초기화합니다. 다른 그룹과 개인 인벤토리 백업은 유지합니다. 확인 요청 없이 `reset confirm`을 입력하면 실행되지 않습니다.

그룹 이름을 생략하면 자신의 참여 그룹 또는 `group select`로 선택한 관리 대상을 사용합니다. 확인 대기 중 그룹 구성이나 진행 세션이 바뀌면 다시 확인해야 합니다.

## 명령어

| 명령어 | 권한 | 동작 |
|---|---|---|
| `/invcaptive`, `/inv` | play (기본 모두) | 그룹 선택 창 |
| `/invcaptive join <그룹>` | play | 기존 진행을 유지하며 그룹 참여 |
| `/invcaptive solo` | play | 자기 전용 1인 그룹 참여·재개 |
| `/invcaptive leave` | play | 참여 종료 및 개인 인벤토리 복원 |
| `/invcaptive group list` | command (OP) | 그룹과 참여 가능 명단 확인 |
| `/invcaptive group create <그룹>` | command | 새 공개 그룹 생성 |
| `/invcaptive group set <그룹> <이름...>` | command | 이름별 참여 가능 명단 설정, 없는 그룹은 생성 |
| `/invcaptive group open <그룹>` | command | 그룹 공개 전환 |
| `/invcaptive group select <그룹>` | command | 조회·관리 대상 선택, 실제 참여 그룹은 유지 |
| `/invcaptive reset [그룹]` | command | 초기화 확인 요청 |
| `/invcaptive reset confirm [그룹]` | command | 30초 안에 초기화 확인 |
| `/invcaptive stop [그룹]` | command | 진행도 보존 및 그룹 일시 중지, 개인 인벤토리 복원 |
| `/invcaptive blocks [broken\|unbroken\|all] [페이지] [검색어]`, `/q ...` | blocks (기본 모두) | 해당 그룹의 블록 진행도 |
| `/invcaptive list` | command | 칸 해제·봉인 조건 확인, 클릭으로 관리자 해제 |
| `/invcaptive deathpenalty [on\|off]` | command | 서버 공통 사망 페널티 설정 |
| `/invcaptive deathpenalty difficulty [normal\|hard\|extreme]` | command | 서버 공통 사망 페널티 난이도 |
| `/invcaptive excluded` | blocks | 제외 블록 목록 |
| `/invcaptive exclude [list\|add <블록>\|remove <블록>]` | command | 제외 블록 편집, 재시작 후 적용 |

권한 노드는 `invcaptive.play`, `invcaptive.command`, `invcaptive.blocks`입니다. 콘솔은 `group select <그룹>`으로 조회·관리 대상을 선택합니다.

## 게임 규칙

- 일반 칸 36개, 방어구 4칸, 보조 손 1칸을 그룹 안에서 공유합니다.
- 시드로 정해진 블록을 **파괴**하면 대응 칸이 열리고 황금 사과가 지급됩니다. 획득 조건이 아닙니다.
- 그룹 구성원 사망 시 해당 그룹의 잠기지 않은 칸에 있던 아이템이 사망 위치에 떨어집니다. 잠금·봉인 표시는 떨어지지 않습니다.
- 사망 페널티는 기본 꺼짐입니다. 켜면 사망한 플레이어의 그룹에서 핫바 첫 칸을 제외한 열린 칸 하나가 봉인됩니다.
- 봉인 조건은 아이템 획득, 보스 처치, 블록 파괴입니다. 획득 판정은 해당 그룹의 공유 인벤토리만 확인합니다.
- Normal은 봉인 수가 열린 칸의 절반 미만이 되도록 제한하고, Hard는 제한이 없습니다. Extreme은 칸 해제에 쓰이지 않은 기파괴 블록도 봉인 조건에 포함합니다.
- 블록 목록은 한국어·영문 검색과 범위·페이지 이동을 지원합니다. 칸 표기는 핫바 `0-1`~`0-9`, 인벤토리 `행-열`, 방어구·보조 손 이름입니다.

## 저장 파일 (`plugins/InvCaptive/`)

| 파일 | 내용 |
|---|---|
| `groups.yml` | 그룹별 참여 가능 이름, UUID별 실제 참여 그룹 |
| `groups/<그룹>/inventory.yml` | 공유·시작 여부, 아이템과 칸 잠금·봉인 |
| `groups/<그룹>/broken-blocks.yml` | 파괴·칸 해제 기록 |
| `personal-inventories.yml` | 참여 전 개인 인벤토리 백업 |
| `config.yml` | 시드, 서버 공통 사망 페널티 및 업데이트 설정 |
| `excluded-blocks.txt` | 칸 해제 후보에서 제외할 블록 |

정상 종료, 월드 저장, 플레이어 퇴장 및 그룹 설정·참여 변경 시 저장합니다. 데이터 폴더 전체를 유지하세요.

기존 단일 공유 버전의 `inventory.yml`이 있고 `groups.yml`이 없는 첫 실행에서는 진행도를 `legacy` 그룹으로 옮기고 서버가 알고 있는 기존 플레이어를 연결합니다. 원본 `inventory.yml`과 `broken-blocks.yml`은 남겨두며 이후에는 그룹별 파일을 사용합니다. 기존 버전에는 참여 전 백업이 없으므로 이전 개인 인벤토리를 소급 복원하지는 못합니다.

`excluded-blocks.txt`에는 한 줄에 Material 이름 하나 또는 쉼표 구분으로 적으며 `#` 뒤는 주석입니다. 후보 변경 시 시드가 같아도 해제 조건이 바뀔 수 있으므로 진행도를 백업한 뒤 변경하세요. 초기화가 필요하면 확인을 거치는 `reset`을 사용합니다.
