package io.micronaut.data.processor.visitors.finders

import io.micronaut.data.model.DataType
import io.micronaut.data.processor.visitors.AbstractDataSpec
import io.micronaut.inject.ast.ClassElement
import spock.lang.Shared

class TypeUtilsResolveDataTypeSpec extends AbstractDataSpec {

    static final Map<String, DataType> EXPECTED = [
        pBoolean:         DataType.BOOLEAN,
        pByte:            DataType.BYTE,
        pChar:            DataType.CHARACTER,
        pShort:           DataType.SHORT,
        pInt:             DataType.INTEGER,
        pLong:            DataType.LONG,
        pFloat:           DataType.FLOAT,
        pDouble:          DataType.DOUBLE,
        pBooleanArray:    DataType.BOOLEAN_ARRAY,
        pByteArray:       DataType.BYTE_ARRAY,
        pCharArray:       DataType.CHARACTER_ARRAY,
        pShortArray:      DataType.SHORT_ARRAY,
        pIntArray:        DataType.INTEGER_ARRAY,
        pLongArray:       DataType.LONG_ARRAY,
        pFloatArray:      DataType.FLOAT_ARRAY,
        pDoubleArray:     DataType.DOUBLE_ARRAY,
        string:           DataType.STRING,
        wBoolean:         DataType.BOOLEAN,
        wByte:            DataType.BYTE,
        wCharacter:       DataType.CHARACTER,
        wShort:           DataType.SHORT,
        wInteger:         DataType.INTEGER,
        wLong:            DataType.LONG,
        wFloat:           DataType.FLOAT,
        wDouble:          DataType.DOUBLE,
        bigDecimal:       DataType.BIGDECIMAL,
        bigInteger:       DataType.BIGDECIMAL,
        uuid:             DataType.UUID,
        localDate:        DataType.DATE,
        localDateTime:    DataType.TIMESTAMP,
        localTime:        DataType.TIMESTAMP,
        instant:          DataType.TIMESTAMP,
        offsetDateTime:   DataType.TIMESTAMP,
        zonedDateTime:    DataType.TIMESTAMP,
        uri:              DataType.STRING,
        url:              DataType.STRING,
        locale:           DataType.STRING,
        stringArray:      DataType.STRING_ARRAY,
        wIntegerArray:    DataType.INTEGER_ARRAY,
        uuidArray:        DataType.UUID_ARRAY,
        charset:          DataType.STRING,
        timeZone:         DataType.STRING,
        duration:         DataType.DURATION,
        date:             DataType.DATE,
        timestamp:        DataType.TIMESTAMP,
        object:           DataType.OBJECT
    ]

    @Shared
    Map<String, Object> resolved

    def setupSpec() {
        resolved = buildClassElement('''
package test;

import io.micronaut.data.model.DataType;

class DataTypes {
    boolean pBoolean;
    byte pByte;
    char pChar;
    short pShort;
    int pInt;
    long pLong;
    float pFloat;
    double pDouble;
    boolean[] pBooleanArray;
    byte[] pByteArray;
    char[] pCharArray;
    short[] pShortArray;
    int[] pIntArray;
    long[] pLongArray;
    float[] pFloatArray;
    double[] pDoubleArray;
    String string;
    Boolean wBoolean;
    Byte wByte;
    Character wCharacter;
    Short wShort;
    Integer wInteger;
    Long wLong;
    Float wFloat;
    Double wDouble;
    java.math.BigDecimal bigDecimal;
    java.math.BigInteger bigInteger;
    java.util.UUID uuid;
    java.time.LocalDate localDate;
    java.time.LocalDateTime localDateTime;
    java.time.LocalTime localTime;
    java.time.Instant instant;
    java.time.OffsetDateTime offsetDateTime;
    java.time.ZonedDateTime zonedDateTime;
    java.net.URI uri;
    java.net.URL url;
    java.util.Locale locale;
    String[] stringArray;
    Integer[] wIntegerArray;
    java.util.UUID[] uuidArray;
    java.nio.charset.Charset charset;
    java.util.TimeZone timeZone;
    java.time.Duration duration;
    java.util.Date date;
    java.sql.Timestamp timestamp;
    Object object;
}
''', { ClassElement element ->
            Map<String, DataType> byField = [:]
            Map<String, String> fieldByTypeName = [:]
            Map<String, String> fieldByPrimitiveArrayName = [:]
            for (def field : element.getFields()) {
                ClassElement type = field.type
                DataType dataType = TypeUtils.resolveDataType(type, [:])
                byField[field.name] = dataType
                if (!type.isArray()) {
                    fieldByTypeName[type.name] = field.name
                } else if (type.isPrimitive()) {
                    fieldByPrimitiveArrayName[type.name] = field.name
                }
            }
            ClassElement string = element.getFields().find { it.name == 'string' }.type
            ClassElement object = element.getFields().find { it.name == 'object' }.type
            return [
                byField              : byField,
                fieldByTypeName           : fieldByTypeName,
                fieldByPrimitiveArrayName : fieldByPrimitiveArrayName,
                configuredString     : TypeUtils.resolveDataType(string, ['java.lang.CharSequence': DataType.JSON]),
                configuredObject     : TypeUtils.resolveDataType(object, ['java.lang.Object': DataType.JSON])
            ]
        })
    }

    void "test resolve data type of #field"(String field, DataType expected) {
        expect:
        resolved.byField[field] == expected

        where:
        field << EXPECTED.keySet()
        expected = EXPECTED[field]
    }

    void "test configured data types are used after the standard types"() {
        expect:
        resolved.configuredString == DataType.STRING
        resolved.configuredObject == DataType.JSON
    }

    void "test the fast path maps agree with the expected data types"() {
        expect:
        TypeUtils.STANDARD_DATA_TYPES.every { name, dataType -> EXPECTED[resolved.fieldByTypeName[name]] == dataType }
        TypeUtils.PRIMITIVE_DATA_TYPES.every { name, dataType -> EXPECTED[resolved.fieldByTypeName[name]] == dataType }
        TypeUtils.PRIMITIVE_ARRAY_DATA_TYPES.every { name, dataType -> EXPECTED[resolved.fieldByPrimitiveArrayName[name]] == dataType }
    }
}
