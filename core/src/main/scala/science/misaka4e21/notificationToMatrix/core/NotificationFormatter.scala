package science.misaka4e21.notificationToMatrix.core

object NotificationFormatter {
  def format(
      title: Option[String],
      text: Option[String],
      bigText: Option[String]
  ): Option[String] = {
    val cleanTitle = clean(title)
    val cleanBody = clean(bigText).orElse(clean(text))

    (cleanTitle, cleanBody) match {
      case (Some(titleValue), Some(bodyValue)) if titleValue == bodyValue =>
        Some(titleValue)
      case (Some(titleValue), Some(bodyValue)) =>
        Some(titleValue + "\n" + bodyValue)
      case (Some(titleValue), None) =>
        Some(titleValue)
      case (None, Some(bodyValue)) =>
        Some(bodyValue)
      case _ =>
        None
    }
  }

  private def clean(value: Option[String]): Option[String] =
    value.map(_.trim).filter(_.nonEmpty)
}
