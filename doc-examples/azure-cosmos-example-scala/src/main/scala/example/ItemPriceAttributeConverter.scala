package example

import io.micronaut.core.convert.ConversionContext
import io.micronaut.data.model.runtime.convert.AttributeConverter
import jakarta.inject.Singleton

@Singleton // <1>
class ItemPriceAttributeConverter extends AttributeConverter[ItemPrice, java.lang.Double]:

  override def convertToPersistedValue(bookPrice: ItemPrice, context: ConversionContext): java.lang.Double = // <2>
    if bookPrice == null then null else bookPrice.price

  override def convertToEntityValue(value: java.lang.Double, context: ConversionContext): ItemPrice = // <3>
    if value == null then null else ItemPrice(value)
