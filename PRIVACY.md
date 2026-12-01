# Privacy Policy / 개인정보 처리방침

**Effective Date / 시행일:** 2026-12-01  
**Developer / 개발자:** Hyeok Yoo (`io.github.hyeokyoo.tabqp`)

---

## English

**Tab Quick Panel** is a 100% offline, open-source Xposed module. We respect your privacy and do not collect, store, transmit, or share any personal data.

1. **No Data Collection:** The app contains no analytics, telemetry, crash-reporting SDKs, advertisements, or user tracking of any kind.
2. **No Network Access:** The app requests **zero Android permissions** — it does not declare `INTERNET` or `ACCESS_NETWORK_STATE` and cannot transmit data off your device.
3. **Local Preferences Only:** Settings configured in the app are stored strictly on your device using Android `SharedPreferences` (shared read-only with `com.android.systemui` via LSPosed/Vector's `xposedsharedprefs` mechanism).
4. **System UI Hook & Root Usage:**
   - Inside `com.android.systemui`, hooks operate solely in memory to adjust layout, blur, and notification presentation. Notification contents are never logged, saved, or transmitted.
   - Root (`su`) is invoked **only** when you explicitly tap the **Restart System UI** button and confirm the dialog, strictly to restart the `com.android.systemui` process.
5. **Contact:** For privacy questions or concerns, please open an issue at [github.com/hyeok-yoo/oneui-tab-quickpanel/issues](https://github.com/hyeok-yoo/oneui-tab-quickpanel/issues).

---

## 한국어

**Tab Quick Panel**은 100% 오프라인으로 동작하는 오픈소스 Xposed 모듈입니다. 사용자의 어떠한 개인정보도 수집, 저장, 외부 전송 또는 제3자 제공하지 않습니다.

1. **개인정보 미수집:** 본 앱은 분석 도구(Analytics), 텔레메트리, 외부 크래시 리포팅 SDK, 광고 또는 사용자 추적 기능을 전혀 포함하지 않습니다.
2. **네트워크 권한 없음:** 본 앱은 `INTERNET`을 포함해 **어떠한 Android 권한도 요청하지 않으며**, 기기 외부로 데이터를 전송할 수 없습니다.
3. **기기 내부 설정 저장:** 앱에서 변경한 설정값은 기기 내부의 Android `SharedPreferences`(LSPosed/Vector의 `xposedsharedprefs` 읽기 전용 브리지)에만 저장됩니다.
4. **System UI 훅 및 루트(`su`) 사용 범위:**
   - `com.android.systemui` 내부 훅은 레이아웃·블러·알림 배치 조정만을 위해 메모리상에서 동작하며, 알림 내용을 기록·저장·전송하지 않습니다.
   - 루트(`su`) 권한은 사용자가 **System UI 재시작** 버튼을 직접 누르고 확인 창에서 승인한 경우에만 `com.android.systemui` 프로세스를 재시작하는 용도로 제한 사용됩니다.
5. **문의:** 개인정보 관련 문의는 [GitHub Issues](https://github.com/hyeok-yoo/oneui-tab-quickpanel/issues)를 통해 남겨 주세요.
