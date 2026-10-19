package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantEvent
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarState
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatAvatarTest {
  private val asked = ChatTurn("hi")

  @Test
  fun aConversationWithNothingSentRests() {
    assertEquals(AvatarState.Idle, chatAvatarState(null, paused = false))
  }

  @Test
  fun anAnswerThatHasNotStartedIsThinking() {
    assertEquals(AvatarState.Thinking, chatAvatarState(asked, paused = false))
  }

  @Test
  fun anAnswerBeingWrittenOrUsingAToolIsWorking() {
    assertEquals(AvatarState.Working, chatAvatarState(asked.copy(text = "Here"), paused = false))
    assertEquals(AvatarState.Working, chatAvatarState(asked.copy(status = "Reading your notes"), paused = false))
  }

  @Test
  fun aQuestionToThePersonIsWaiting() {
    val ask = AssistantEvent.Ask("1", "Save a note", "title: x")
    assertEquals(AvatarState.Waiting, chatAvatarState(asked.copy(status = "Saving", asking = ask), paused = false))
  }

  @Test
  fun aFailureIsBlockedAndAWholeAnswerIsDone() {
    assertEquals(AvatarState.Blocked, chatAvatarState(asked.settled(failed = true).copy(failure = "No answer"), paused = false))
    assertEquals(AvatarState.Done, chatAvatarState(asked.settled().copy(text = "Done", complete = true), paused = false))
  }

  @Test
  fun aStoppedOrStoredAnswerRests() {
    assertEquals(AvatarState.Idle, chatAvatarState(ChatTurn("hi", text = "Earlier", working = false), paused = false))
    assertEquals(AvatarState.Idle, chatAvatarState(asked.settled().copy(text = "Half"), paused = false))
  }

  @Test
  fun aPausedAgentShowsAsTheSettingsSay() {
    assertEquals(AvatarState.Blocked, chatAvatarState(null, paused = true))
    assertEquals(AvatarState.Idle, chatAvatarState(null, paused = true, AvatarSettings(pausedAs = AvatarState.Idle)))
  }
}
