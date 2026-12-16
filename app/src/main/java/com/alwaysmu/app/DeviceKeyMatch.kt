package com.alwaysmu.app

/** Stesso dispositivo, anche rinominato: chiave uguale o stessi tipo e indirizzo noto. */
object DeviceKeyMatch {
    fun same(a: DeviceKey?, b: DeviceKey?): Boolean {
        if (a == null || b == null) return false
        return a == b || (a.kind == b.kind && a.addr.isNotEmpty() && a.addr == b.addr)
    }
}
