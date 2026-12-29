package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

import java.math.BigInteger

@MappedEntity
case class AccountBalance(@Id @GeneratedValue id: Long = 0, balance: BigInteger):

  def addAmount(amount: BigInteger): AccountBalance = copy(balance = balance.add(amount))
