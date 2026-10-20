package com.compose.read.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver

actual fun createDatabaseDriver(): SqlDriver =
    NativeSqliteDriver(ReaderDatabase.Schema, "reader.db")
