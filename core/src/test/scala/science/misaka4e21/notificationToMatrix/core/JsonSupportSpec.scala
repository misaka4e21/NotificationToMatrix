package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

class JsonSupportSpec {
  @Test
  def quotesAndUnescapesControlCharacters(): Unit = {
    val input =
      "line1" + 10.toChar + "line2" + 9.toChar +
        "quote" + 34.toChar + "slash" + 92.toChar + "control" + 1.toChar

    val encoded = JsonSupport.quote(input)

    assertEquals(34.toChar, encoded.charAt(0))
    assertEquals(34.toChar, encoded.charAt(encoded.length - 1))
    assertFalse(encoded.exists(_ < 32))
    assertTrue(encoded.contains(92.toChar.toString + "n"))
    assertTrue(encoded.contains(92.toChar.toString + "t"))
    assertTrue(encoded.contains(92.toChar.toString + "u0001"))

    val wrapper = "{" + JsonSupport.quote("value") + ":" + encoded + "}"
    assertEquals(Some(input), JsonSupport.stringField(wrapper, "value"))
  }

  @Test
  def readsOnlyTopLevelStringFields(): Unit = {
    val json =
      "{" +
        JsonSupport.quote("nested") + ":{" +
        JsonSupport.quote("error") + ":" + JsonSupport.quote("nested-error") +
        "}," +
        JsonSupport.quote("error") + ":" + JsonSupport.quote("top-level") +
        "}"

    assertEquals(Some("top-level"), JsonSupport.stringField(json, "error"))
  }

  @Test
  def decodesUnicodeEscapes(): Unit = {
    val escapedValue = 34.toChar.toString + 92.toChar + "u0021room" + 34.toChar
    val json = "{" + JsonSupport.quote("room_id") + ":" + escapedValue + "}"

    assertEquals(Some("!room"), JsonSupport.stringField(json, "room_id"))
  }

  @Test
  def returnsNoneForMissingOrNonStringFields(): Unit = {
    val json =
      "{" +
        JsonSupport.quote("ok") + ":" + JsonSupport.quote("yes") + "," +
        JsonSupport.quote("count") + ":2" +
        "}"

    assertEquals(None, JsonSupport.stringField(json, "missing"))
    assertEquals(None, JsonSupport.stringField(json, "count"))
    assertEquals(None, JsonSupport.stringField("not json", "ok"))
  }
}
