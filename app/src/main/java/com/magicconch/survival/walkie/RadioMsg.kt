package com.magicconch.survival.walkie

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** 무전기·비콘이 화면에 알리는 상태 문구. 글자 대신 리소스 id 와 인자를 들고 있어 화면 언어에 맞게 읽는다. */
data class RadioMsg(@StringRes val res: Int, val args: List<Any> = emptyList()) {
    @Composable
    fun text(): String = stringResource(res, *args.toTypedArray())

    fun text(ctx: Context): String = ctx.getString(res, *args.toTypedArray())
}
