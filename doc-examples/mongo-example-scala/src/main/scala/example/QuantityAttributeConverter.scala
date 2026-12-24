package example

import io.micronaut.core.convert.ConversionContext
import io.micronaut.data.model.runtime.convert.AttributeConverter
import jakarta.inject.Singleton

@Singleton // <1>
class QuantityAttributeConverter extends AttributeConverter[Quantity, Integer]:

  // <2>
  override def convertToPersistedValue(quantity: Quantity, context: ConversionContext): Integer =
    if quantity == null then null else quantity.amount

  // <3>
  override def convertToEntityValue(value: Integer, context: ConversionContext): Quantity =
    if value == null then null else Quantity(value)
