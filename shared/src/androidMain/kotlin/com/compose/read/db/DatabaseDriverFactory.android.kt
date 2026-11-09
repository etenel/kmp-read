package com.compose.read.db

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

actual fun createDatabaseDriver(): SqlDriver =
    AndroidSqliteDriver(
        schema = ReaderDatabase.Schema,
        context = requireNotNull(appContext) { "initDatabase 尚未调用，请先在 Application.onCreate 中初始化" },
        name = "reader.db",
    )

/** 持有应用级 [Context]，由入口处初始化。 */
internal var appContext: Context? = null

/** 初始化数据库驱动的应用上下文，应在 Application.onCreate 中调用。 */
fun initDatabase(context: Context) {
    appContext = context.applicationContext
}
