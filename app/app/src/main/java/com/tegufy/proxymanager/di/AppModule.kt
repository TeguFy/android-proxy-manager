package com.tegufy.proxymanager.di

import android.content.Context
import androidx.room.Room
import com.tegufy.proxymanager.data.*
import com.tegufy.proxymanager.root.IptablesManager
import com.tegufy.proxymanager.root.ProxyTester
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ProxyDatabase =
        Room.databaseBuilder(context, ProxyDatabase::class.java, "proxy_manager.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideProxyDao(db: ProxyDatabase): ProxyDao = db.proxyDao()

    @Provides
    fun provideAppProxyDao(db: ProxyDatabase): AppProxyDao = db.appProxyDao()

    @Provides
    @Singleton
    fun provideProxyRepository(
        @ApplicationContext context: Context,
        proxyDao: ProxyDao,
        appProxyDao: AppProxyDao
    ): ProxyRepository = ProxyRepository(context, proxyDao, appProxyDao)

    @Provides
    @Singleton
    fun provideIptablesManager(): IptablesManager = IptablesManager()

    @Provides
    @Singleton
    fun provideProxyTester(): ProxyTester = ProxyTester()
}
