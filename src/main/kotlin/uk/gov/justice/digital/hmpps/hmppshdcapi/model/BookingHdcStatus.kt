package uk.gov.justice.digital.hmpps.hmppshdcapi.model

import io.swagger.v3.oas.annotations.media.Schema
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.PauseReasonType

data class BookingHdcStatus(
  @field:Schema(description = "The prison internal booking ID for the person on this licence", example = "989898")
  val bookingId: Long,

  @field:Schema(description = "The current HDC status code for this licence", example = "UNDETERMINED")
  val status: HdcStatus,

  @field:Schema(
    description = "The reason the HDC licence is paused",
    example = "RISK_CHECKS_FAILED",
  )
  val pauseReasonType: PauseReasonType? = null,
)
