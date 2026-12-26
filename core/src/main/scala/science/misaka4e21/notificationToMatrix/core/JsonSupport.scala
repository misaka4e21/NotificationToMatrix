package science.misaka4e21.notificationToMatrix.core

private[core] object JsonSupport {
  private val Backslash = 92.toChar
  private val DoubleQuote = '"'

  def quote(value: String): String = {
    val builder = new StringBuilder(value.length + 2)
    builder.append(DoubleQuote)
    var index = 0
    while (index < value.length) {
      val character = value.charAt(index)
      if (character == DoubleQuote) {
        builder.append(Backslash).append(DoubleQuote)
      } else if (character == Backslash) {
        builder.append(Backslash).append(Backslash)
      } else if (character == 8.toChar) {
        builder.append(Backslash).append('b')
      } else if (character == 12.toChar) {
        builder.append(Backslash).append('f')
      } else if (character == 10.toChar) {
        builder.append(Backslash).append('n')
      } else if (character == 13.toChar) {
        builder.append(Backslash).append('r')
      } else if (character == 9.toChar) {
        builder.append(Backslash).append('t')
      } else if (character < 32) {
        builder.append(Backslash).append('u').append("%04x".format(character.toInt))
      } else {
        builder.append(character)
      }
      index += 1
    }
    builder.append(DoubleQuote).toString()
  }

  def stringField(json: String, field: String): Option[String] = {
    if (json == null || field == null) return None

    var position = skipWhitespace(json, 0)
    if (position >= json.length || json.charAt(position) != '{') return None

    var depth = 0
    while (position < json.length) {
      val character = json.charAt(position)
      if (character == DoubleQuote) {
        parseString(json, position) match {
          case Some((text, nextPosition)) =>
            position = nextPosition
            if (depth == 1) {
              val afterText = skipWhitespace(json, position)
              if (afterText < json.length && json.charAt(afterText) == ':') {
                val valueStart = skipWhitespace(json, afterText + 1)
                if (valueStart >= json.length) return None
                if (json.charAt(valueStart) == DoubleQuote) {
                  parseString(json, valueStart) match {
                    case Some((value, valueEnd)) =>
                      if (text == field) return Some(value)
                      position = valueEnd
                    case None => return None
                  }
                } else {
                  if (text == field) return None
                  position = valueStart
                }
              }
            }
          case None => return None
        }
      } else if (character == '{' || character == '[') {
        depth += 1
        position += 1
      } else if (character == '}' || character == ']') {
        depth -= 1
        position += 1
        if (depth == 0) return None
      } else {
        position += 1
      }
    }
    None
  }

  private def skipWhitespace(json: String, start: Int): Int = {
    var position = start
    while (position < json.length) {
      val character = json.charAt(position)
      if (character == ' ' || character == 10.toChar || character == 13.toChar || character == 9.toChar) {
        position += 1
      } else {
        return position
      }
    }
    position
  }

  private def parseString(json: String, quoteIndex: Int): Option[(String, Int)] = {
    val builder = new StringBuilder()
    var position = quoteIndex + 1
    while (position < json.length) {
      val character = json.charAt(position)
      if (character == DoubleQuote) {
        return Some((builder.toString(), position + 1))
      } else if (character == Backslash) {
        position += 1
        if (position >= json.length) return None
        json.charAt(position) match {
          case '"'          => builder.append(DoubleQuote)
          case b if b == Backslash => builder.append(Backslash)
          case '/'          => builder.append('/')
          case 'b'          => builder.append(8.toChar)
          case 'f'          => builder.append(12.toChar)
          case 'n'          => builder.append(10.toChar)
          case 'r'          => builder.append(13.toChar)
          case 't'          => builder.append(9.toChar)
          case 'u' =>
            if (position + 4 >= json.length) return None
            val hex = json.substring(position + 1, position + 5)
            try {
              builder.append(Integer.parseInt(hex, 16).toChar)
              position += 4
            } catch {
              case _: NumberFormatException => return None
            }
          case _ => return None
        }
      } else if (character < 32) {
        return None
      } else {
        builder.append(character)
      }
      position += 1
    }
    None
  }
}
