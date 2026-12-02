<div align="center">

<img src="docs/images/app-icon.png" alt="Tab Quick Panel 아이콘" width="88" />

# COS Tab Quick Panel

**ColorOS 17 (Android 17) 태블릿용 대화면 듀얼 셰이드 · 8열 퀵패널 Xposed 모듈**

[English](README.md) · **한국어**

<p>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel"><img src="https://img.shields.io/badge/ColorOS-17%20(Android%2017)-00B483?style=for-the-badge&logo=android&logoColor=white" alt="ColorOS 17" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel"><img src="https://img.shields.io/badge/Xposed-LSPosed%20%2F%20Vector-387AFF?style=for-the-badge&logo=android&logoColor=white" alt="LSPosed / Vector" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/releases"><img src="https://img.shields.io/badge/Release-v0.1.0-0EA5E9?style=for-the-badge" alt="Release v0.1.0" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-22C55E?style=for-the-badge" alt="License GPL-3.0" /></a>
</p>

<p>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/stargazers"><img src="https://img.shields.io/github/stars/CyberK1911/COS-tab-quickpanel?style=flat-square&logo=github&color=F59E0B" alt="GitHub Stars" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/issues"><img src="https://img.shields.io/github/issues/CyberK1911/COS-tab-quickpanel?style=flat-square&color=6366F1" alt="GitHub Issues" /></a>
  <img src="https://img.shields.io/badge/Languages-English%20%7C%20%ED%95%9C%EA%B5%AD%EC%96%B4-64748B?style=flat-square" alt="Languages" />
</p>

<p>
  <a href="#적용-전후-비교">전후 비교</a> ·
  <a href="#가로--세로-화면-구분">가로·세로 구분</a> ·
  <a href="#주요-기능">주요 기능</a> ·
  <a href="#지원-환경">지원 환경</a> ·
  <a href="#설치-방법">설치</a> ·
  <a href="#기여-안내">기여</a> ·
  <a href="#개인정보-및-보안">개인정보</a> ·
  <a href="#라이선스">라이선스</a>
</p>

</div>

---

**COS Tab Quick Panel**은 [oneui-tab-quickpanel](https://github.com/hyeok-yoo/oneui-tab-quickpanel)을 **ColorOS 17 (Android 17)** 태블릿 환경에 맞게 포팅한 Xposed 모듈입니다. 어느 쪽에서 내려도 **왼쪽 알림창**과 **오른쪽 8열 퀵패널**을 동시에 표시하며, 순정 ColorOS 블러·다크/라이트 모드·세로 슬라이더를 그대로 유지합니다.

---

## 적용 전후 비교

### ❌ 적용 전 — 순정 ColorOS 17 대화면 태블릿

대화면 태블릿에서도 순정 ColorOS 17 분리형 패널은 한 번에 **한쪽 측면 팝오버**만 띄웁니다.

- **화면의 절반 이상이 비어 있음** — 알림창과 빠른 설정창이 한쪽에만 좁게 표시됩니다.
- **알림과 퀵패널 동시 확인 불가** — 알림창과 빠른 설정창(`OplusPanelViewPager`)을 번갈아 내려야 합니다.
- **좁은 가로 4열 그리드** — 가로 화면에서도 4열 제한이 적용됩니다.

![순정 ColorOS 17 적용 전](docs/images/before-stock.jpg)

---

### ⚡ 한눈에 보는 변화

| 항목 | 순정 ColorOS 17 | COS Tab Quick Panel |
| :--- | :--- | :--- |
| **화면 활용도** | 한쪽 측면 단일 패널 | **좌·우 전체 폭을 활용하는 듀얼 패널** |
| **알림 + 퀵패널** | 좌·우 따로 열림 (동시 불가) | **어느 쪽에서 내려도 한 번에 동시 표시** |
| **퀵패널 그리드 (가로)** | 좁은 4열 | **넓은 8열 그리드 (대형·일반 타일 전체 8열 배치 지원)** |
| **가로 · 세로 배치** | 4열 고정 | **가로 8열 + 세로 듀얼 셰이드 지원** |
| **제스처 및 닫기 동작** | 개별 패널만 반응 | **양쪽 어느 쪽에서도 동시 열기 및 닫기** |

---

### ✅ 적용 후 — 듀얼 셰이드 (다크 모드)

한 번만 내리면 왼쪽에는 **알림 카드**, 오른쪽에는 **8열 퀵패널**이 동시에 열리며, 편집 모드에서 8열 전체에 대형 타일과 일반 타일을 자유롭게 배치할 수 있습니다.

![듀얼 셰이드 다크 모드](docs/images/after-dual-dark.jpg)

### ✅ 적용 후 — 듀얼 셰이드 (라이트 모드)

라이트 모드 및 순정 배경 블러 스타일이 양쪽 패널에 자연스럽게 적용됩니다.

![듀얼 셰이드 라이트 모드](docs/images/after-dual-light.jpg)

---

## 가로 · 세로 화면 구분

| 항목 | 가로 화면 | 세로 화면 |
| :--- | :--- | :--- |
| **듀얼 셰이드 (좌·우 동시)** | 지원 (왼쪽 알림창 + 오른쪽 8열 퀵패널) | 지원 (왼쪽 알림창 + 오른쪽 퀵패널) |
| **퀵패널 그리드** | **8열** (대형·일반 타일 추가 지원) | **순정 4열** |
| **알림 배치** | 왼쪽 카드 단일 열 | 왼쪽 카드 단일 열 |
| **마스터 스위치** | 가로·세로 공통 적용 | 가로·세로 공통 적용 |

### 세로 화면 — 듀얼 셰이드

세로 화면에서도 양쪽 패널을 동시에 표시합니다.

<p align="center">
  <img src="docs/images/after-portrait.jpg" alt="듀얼 셰이드 세로 화면" width="640" />
</p>

---

## 설정 앱 UI

실시간 미리보기 캔버스, **전체 ON/OFF 마스터 스위치**, **즉시** / **재시작** 배지 구분, 앱 내 **System UI 재시작** 버튼을 제공합니다.

![설정 화면 라이트 모드](docs/images/ko/settings-light.png)

![설정 화면 다크 모드](docs/images/ko/settings-dark.png)

---

## 주요 기능

- **듀얼 셰이드 동시 표시 (한 번 당김)**
  - `OplusPanelViewPagerController` / `OplusSeparateQSManager` 훅을 통해 화면 어느 쪽에서 내려도 알림창(좌)과 퀵패널(우)이 함께 열립니다.
  - ColorOS 순정 겹침 방지 자동 닫힘 및 닫기 시 깜빡임 현상을 방지합니다.
  - 어느 쪽 패널을 위로 스와이프해도 양쪽 패널이 함께 닫힙니다.
- **가로 8열 퀵패널**
  - `CellCalculatorManager` 너비와 `GridInfoEntity` 열 수를 가로 화면에서 4열에서 **8열**로 확장합니다.
  - `DataConvertorKt.mergeTwoCols` 및 `GridInfoEntity.getGridCol()` 훅으로 편집 모드에서 대형 타일(2x1 / 2x2)과 일반 타일을 8열 전체에 추가할 수 있습니다.
- **헤더 · 타일 확대**
  - 상단 헤더 버튼(`1.3x`)과 가로 원형 타일(`1.2x`) 확대를 지원합니다.
- **크래시 루프 자동 보호 (세이프 모드)**
  - 30초 내 `com.android.systemui`가 4회 이상 재시작되면 모든 훅을 자동으로 건너뜁니다.
  - 모듈을 비활성화하면 순정 퀵패널 상태로 복원됩니다.

---

## 지원 환경

| 항목 | 요구 사양 |
| :--- | :--- |
| **기기** | 대화면 ColorOS 17 태블릿 (Galaxy Tab S9 Ultra `SM-X916B` ColorOS 17 포트 `OPD2514_17.0.0.101` 검증) |
| **OS** | `OplusPanelViewPagerController`가 탑재된 **ColorOS 17 (Android 17)** |
| **Xposed 프레임워크** | LSPosed / Vector (`xposedsharedprefs` 지원, Xposed API 93+) |
| **적용 스코프** | `com.android.systemui` 전용 |
| **필수 순정 설정** | 빠른 설정에서 **알림 및 빠른 설정창 분리 표시** 활성화 |

---

## 설치 방법

1. [Releases](https://github.com/CyberK1911/COS-tab-quickpanel/releases)에서 APK를 받아 설치합니다(또는 아래 소스 빌드).
2. **LSPosed** 또는 **Vector**에서 **COS Tab Quick Panel** 모듈을 켜고 **시스템 UI**(`com.android.systemui`) 스코프를 확인합니다.
3. **COS Tab Quick Panel** 앱을 열어 **Xposed 설정 연동 활성** 표시를 확인합니다.
4. 앱 내 **System UI 재시작** 버튼을 누릅니다(또는 기기 재부팅 / `com.android.systemui` 재시작).

### 문제 발생 시 복구
- OS 업데이트 이후 호환성 문제가 생기면 30초 내 4회 재시작 시 **세이프 모드**가 자동으로 동작해 모든 훅을 비활성화합니다.
- 설정 앱 최상단 마스터 스위치를 끄거나 LSPosed/Vector에서 모듈을 끈 뒤 System UI를 재시작하면 즉시 순정 상태로 돌아갑니다.

---

## 소스 빌드

**JDK 17+** 및 **Android SDK (`compileSdk 35`)**가 필요합니다.

```bash
# 디버그 APK 빌드
./gradlew assembleDebug

# 릴리즈 APK 빌드 (서명 설정 시 자동 서명)
./gradlew assembleRelease
```

### 릴리즈 서명 설정 (선택)

프로젝트 루트에 `.gitignore` 처리된 `keystore.properties` 파일을 두거나:

```properties
storeFile=/path/to/release.jks
storePassword=***
keyAlias=***
keyPassword=***
```

환경 변수(`TABQP_KEYSTORE_PATH`, `TABQP_KEYSTORE_PASSWORD`, `TABQP_KEY_ALIAS`, `TABQP_KEY_PASSWORD`)로 전달할 수 있습니다.

---

## 아키텍처

| 클래스 | 역할 |
| :--- | :--- |
| `MainHook` | 진입점, 크래시 루프 세이프 모드 보호, ColorOS 17 `OplusPanelViewPagerController` 감지 |
| `DualShade` | 좌·우 셰이드 동시 제어, 알림/퀵패널 위치 고정, 겹침 방지 및 깜빡임 차단 |
| `TwoColumn` | 알림 레이아웃 보호 (`NotificationShelf.updateState` 미지원 환경에서 단일 열 유지) |
| `LandscapeArranger` | 가로 8열 그리드 크기(`CellCalculatorManager`) 및 타일 배치를 위한 `GridInfoEntity` / `mergeTwoCols` 훅 |
| `HeaderButtons` | 헤더 버튼(`1.3x`) 및 가로 원형 타일(`1.2x`) 확대 |
| `Prefs` / `SettingsActivity` / `DualShadePreviewView` | `xposedsharedprefs` 연동 및 실시간 미리보기 설정 UI |

---

## 기여 안내

**버그 제보, 기능 제안, 번역, Pull Request 모두 환영합니다!**

- **버그 제보:** [GitHub Issues](https://github.com/CyberK1911/COS-tab-quickpanel/issues)에 **기기 모델**, **ColorOS / Android 버전**, **LSPosed 또는 Vector 버전**, 재현 방법과 함께 `TabQP` 모듈 로그를 올려 주세요(스크린샷·로그에 개인정보가 포함되지 않도록 주의해 주세요).
- **Pull Request:** 큰 레이아웃 변경이나 새 훅 추가는 먼저 Issue로 방향을 공유해 주시면 더 수월하게 반영할 수 있습니다.

---

## 개인정보 및 보안

- **100% 오프라인 · 권한 0개:** `INTERNET`을 포함한 어떠한 Android 권한도 요구하지 않으며, 분석·추적 SDK가 전혀 없고 알림 내용을 저장하거나 외부로 전송하지 않습니다.
- **최소 루트 사용:** 루트(`su`)는 사용자가 앱 내 **System UI 재시작** 버튼을 직접 눌러 확인한 경우에만 `com.android.systemui` 재시작 용도로 실행됩니다.
- 자세한 내용은 [개인정보 처리방침(PRIVACY.md)](PRIVACY.md)을 참고해 주세요.

---

## 라이선스

원본 프로젝트 [oneui-tab-quickpanel](https://github.com/hyeok-yoo/oneui-tab-quickpanel) — Copyright © 2026 **Hyeok Yoo**.  
ColorOS 17 포팅: **CyberK1911**.

**[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**에 따라 배포됩니다. 자유롭게 사용·학습·수정·기여할 수 있으며, 수정본이나 파생 저작물을 재배포할 경우 원저작자 표시와 함께 **전체 소스를 GPL-3.0으로 공개**해야 합니다. GPL-3.0 의무를 따르지 않는 비공개·독점 소프트웨어에 본 코드를 무단 포함하는 행위는 금지됩니다.

---

## 면책 및 상표 고지

본 프로젝트는 OPPO, OnePlus 및 삼성전자와 무관한 비공식 독립 오픈소스 프로젝트입니다. Xposed를 통한 System UI 수정의 책임은 사용자 본인에게 있으며, 본 소프트웨어는 GPL-3.0에 따라 어떠한 보증도 없이 *"있는 그대로(AS IS)"* 제공됩니다.
