package com.magicconch.survival.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 사용자가 저장한 목록 파일을 앱 강제 종료(업데이트 포함)와 전원 차단에도 잃지 않게 읽고 쓴다. */
object SafeFile {
    /** 옆 파일에 다 쓴 뒤 이름만 바꾼다. 도중에 죽어도 기존 파일은 그대로 남는다. */
    fun writeAtomic(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    /**
     * 파일이 없으면 빈 목록을 돌려준다. 읽지 못하면 파일을 옆으로 치워 둔다.
     * 그대로 두면 빈 목록이 다음 저장 때 원본을 덮어써 복구할 길이 사라진다.
     */
    fun <T> loadList(file: File, parse: (String) -> List<T>): List<T> {
        if (!file.exists()) return emptyList()
        return runCatching { parse(file.readText()) }.getOrElse {
            file.renameTo(File(file.parentFile, "${file.name}.broken-${System.currentTimeMillis()}"))
            emptyList()
        }
    }
}
