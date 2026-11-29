package com.package.name.keyboard.contracts

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object KeyboardCommandRepository {
    sealed class Command {
        data class CommitText(val text: String) : Command()
        object Delete : Command()
        object Enter : Command()
        data class SetLayout(val layout: List<List<String>>) : Command()
        object ResetLayout : Command()
        data class SetInputMode(val mode: String) : Command()
    }

    private const val COMMAND_BUFFER_CAPACITY = 64

    private val _commands = MutableSharedFlow<Command>(
        extraBufferCapacity = COMMAND_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val commands: SharedFlow<Command> = _commands.asSharedFlow()

    fun sendCommand(command: Command): Boolean {
        return _commands.tryEmit(command)
    }
}
