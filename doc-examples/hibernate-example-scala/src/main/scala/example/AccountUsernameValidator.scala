package example

import io.micronaut.data.annotation.event.PrePersist
import jakarta.inject.Singleton

@Singleton
class AccountUsernameValidator:

  @PrePersist
  def validateUsername(account: Account): Unit =
    val username = account.username
    if username == null || !username.matches("[a-z0-9]+") then
      throw IllegalArgumentException("Invalid username")
