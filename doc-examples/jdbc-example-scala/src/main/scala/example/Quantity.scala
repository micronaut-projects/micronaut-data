package example

import io.micronaut.data.annotation.TypeDef
import io.micronaut.data.model.DataType

@TypeDef(`type` = DataType.INTEGER, converter = classOf[QuantityAttributeConverter])
case class Quantity(amount: Int)
