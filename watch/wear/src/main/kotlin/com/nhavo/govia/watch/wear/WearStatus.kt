package com.nhavo.govia.watch.wear

/** Wear Engine result codes and what to tell the rider (port of iOS `WatchStatus`). */
object WearStatus {
    /** Our own code: a Huawei callback did not answer in time. */
    const val TIMEOUT = 9999
    const val OK = 0
    const val OK_ALT = 207

    fun isOk(code: Int) = code == OK || code == OK_ALT

    /** Huawei Health no longer accepts our authorization: ask again next time. */
    fun isPermissionError(code: Int) = code in setOf(7, 8, 9, 217, 219)

    /** Codes that can mean the watch app's fingerprint was written in a form Huawei does not match. */
    fun isFingerprintError(code: Int) = code == 206 || code == 216

    fun describe(code: Int, vietnamese: Boolean): String {
        fun t(vi: String, en: String) = if (vietnamese) vi else en
        return when (code) {
            TIMEOUT -> t("đồng hồ không phản hồi (hết thời gian chờ)", "the watch did not respond (timeout)")
            -1 -> t("app chưa có Wear Engine SDK", "the app has no Wear Engine SDK")
            0, 207 -> t("thành công", "success")
            3 -> t("Huawei Health chưa đăng nhập", "not signed in to Huawei Health")
            4, 211 -> t("chưa ghép đồng hồ với Huawei Health", "watch not paired in Huawei Health")
            7, 8, 9, 217, 219 -> t("chưa cấp quyền trong Huawei Health", "permission not granted in Huawei Health")
            13 -> t("phần mềm đồng hồ quá cũ", "watch software is too old")
            14 -> t("Huawei Health quá cũ", "Huawei Health is too old")
            16 -> t("đồng hồ đang mất kết nối", "the watch is disconnected")
            17 -> t("cần tìm lại đồng hồ", "the watch needs to be found again")
            21 -> t("Bluetooth đang tắt", "Bluetooth is off")
            22 -> t("chưa cho phép Bluetooth", "Bluetooth not allowed")
            200 -> t("chưa cài GoVia trên đồng hồ", "GoVia is not installed on the watch")
            201 -> t("GoVia trên đồng hồ chưa mở", "GoVia is not open on the watch")
            202 -> t("GoVia trên đồng hồ đang chạy", "GoVia is running on the watch")
            206 -> t("GoVia trên đồng hồ chưa ở màn hình chính", "GoVia on the watch is not on its home screen")
            212 -> t("chưa cài Huawei Health", "Huawei Health is not installed")
            216 -> t("thông tin Wear Engine không khớp", "Wear Engine details do not match")
            218 -> t("lỗi mạng", "network error")
            220 -> t("cần mở Huawei Health", "open Huawei Health")
            else -> t("mã $code", "code $code")
        }
    }
}
