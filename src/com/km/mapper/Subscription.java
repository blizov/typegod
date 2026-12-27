package com.km.mapper;

import android.content.Context;

/** Подписка. Проверка ключей ещё не подключена, поэтому подписки ни у кого нет. */
final class Subscription {
    static final int FREE_PROFILES = 2;
    static final int FREE_MACROS = 8;

    /** Единственное место, которое нужно поменять при подключении ключей. */
    static boolean active(Context c) {
        return false;
    }
}
