package com.compose.read.db

import app.cash.sqldelight.db.SqlDriver

/** 创建平台相关的 SQLDelight 驱动。 */
expect fun createDatabaseDriver(): SqlDriver
