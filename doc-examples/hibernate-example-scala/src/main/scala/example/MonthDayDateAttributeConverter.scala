package example

import jakarta.persistence.{AttributeConverter, Converter}

import java.sql.Date
import java.time.MonthDay

@Converter
class MonthDayDateAttributeConverter extends AttributeConverter[MonthDay, Date]:

  override def convertToDatabaseColumn(monthDay: MonthDay): Date =
    if monthDay == null then null else Date.valueOf(monthDay.atYear(2000))

  override def convertToEntityAttribute(date: Date): MonthDay =
    if date == null then null else MonthDay.from(date.toLocalDate)
