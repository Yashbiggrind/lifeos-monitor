package com.lifeos.monitor

import android.app.Application
import com.lifeos.monitor.sync.Scheduler

class App : Application() { override fun onCreate() { super.onCreate(); Scheduler.ensure(this) } }
