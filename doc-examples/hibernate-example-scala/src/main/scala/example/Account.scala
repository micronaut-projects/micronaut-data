package example

import jakarta.persistence.{Column, Convert, Entity, GeneratedValue, Id, PrePersist}

import java.nio.charset.StandardCharsets
import java.time.MonthDay
import java.util.Base64

@Entity
class Account(var username: String, var password: String):

  @GeneratedValue
  @Id
  var id: Long = 0

  @Column(columnDefinition = "date")
  @Convert(converter = classOf[MonthDayDateAttributeConverter])
  var paymentDay: MonthDay = null

  def this() = this(null, null)

  @PrePersist
  def encodePassword(): Unit =
    password = Base64.getEncoder.encodeToString(password.getBytes(StandardCharsets.UTF_8))
