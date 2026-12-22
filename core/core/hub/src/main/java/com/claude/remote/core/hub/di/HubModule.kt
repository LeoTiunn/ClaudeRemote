package com.claude.remote.core.hub.di

import com.claude.remote.core.hub.EncryptedHubStore
import com.claude.remote.core.hub.HubStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class HubModule {
    @Binds
    abstract fun bindHubStore(impl: EncryptedHubStore): HubStore
}
