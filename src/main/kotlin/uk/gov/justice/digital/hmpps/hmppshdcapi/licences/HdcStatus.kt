package uk.gov.justice.digital.hmpps.hmppshdcapi.licences

enum class HdcStatus {
  NOT_A_HDC_RELEASE,

  @Deprecated("Use UNDETERMINED")
  NOT_STARTED,
  ELIGIBILITY_CHECKS_COMPLETE,
  UNDETERMINED,
  PAUSED,
  RISK_CHECKS_COMPLETE,
  APPROVED,
}
