package com.package.name.keyboard.contracts

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicLong

object KeyboardCommandRepository {
    sealed class Command {
        data class CommitText(val text: String) : Command()
        object Delete : Command()
        object Enter : Command()
        data class SetLayout(val layout: List<List<String>>) : Command()
        object ResetLayout : Command()
        data class SetInputMode(val mode: String) : Command()
        object ReloadSettings : Command()
        object ReloadDictionaries : Command()
        object RefreshFloatingProfile : Command()
        object RefreshSplitLayout : Command()
        object ReloadLanguagePacks : Command()
    }

    data class DomainRevisions(
        val settingsRevision: Long,
        val dictionaryRevision: Long,
        val languagePackRevision: Long,
    )

    private const val COMMAND_BUFFER_CAPACITY = 64

    private val _commands = MutableSharedFlow<Command>(
        extraBufferCapacity = COMMAND_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val commands: SharedFlow<Command> = _commands.asSharedFlow()

    private val settingsRevision = AtomicLong(0L)
    private val dictionaryRevision = AtomicLong(0L)
    private val languagePackRevision = AtomicLong(0L)

    fun currentRevisions(): DomainRevisions {
        return DomainRevisions(
            settingsRevision = settingsRevision.get(),
            dictionaryRevision = dictionaryRevision.get(),
            languagePackRevision = languagePackRevision.get(),
        )
    }

    fun sendCommand(command: Command): Boolean {
        when (command) {
            is Command.ReloadSettings,
            is Command.RefreshFloatingProfile,
            is Command.RefreshSplitLayout,
            -> settingsRevision.incrementAndGet()
            is Command.ReloadDictionaries -> dictionaryRevision.incrementAndGet()
            is Command.ReloadLanguagePacks -> languagePackRevision.incrementAndGet()
            else -> Unit
        }
        return _commands.tryEmit(command)
    }
}
