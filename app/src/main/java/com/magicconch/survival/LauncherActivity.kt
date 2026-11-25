package com.magicconch.survival

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * 런처 아이콘의 짧은 진입점. 아이콘 교체가 진행 중인 앱 화면의 작업을 닫지 않게 분리한다.
 * 별칭(activity-alias)이 아니라 실제 액티비티여야 Play 가 앱 이름과 아이콘을 읽는다.
 */
abstract class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
        finish()
    }
}

/** 평소 아이콘. 컴포넌트 이름은 예전 별칭과 같아 홈 화면 아이콘이 유지된다. */
class NormalLauncher : LauncherActivity()

/** 재난 모드 아이콘. */
class DisasterLauncher : LauncherActivity()
