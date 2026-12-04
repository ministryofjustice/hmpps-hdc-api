package uk.gov.justice.digital.hmpps.hmppshdcapi.licences

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStage.ELIGIBILITY
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStage.PROCESSING_RO
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.APPROVED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.ELIGIBILITY_CHECKS_COMPLETE
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.NOT_A_HDC_RELEASE
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.NOT_STARTED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.PAUSED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.RISK_CHECKS_COMPLETE
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus.UNDETERMINED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.PauseReasonType.ADDRESS_WITHDRAWN
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.PauseReasonType.POSTPONED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.PauseReasonType.RISK_CHECKS_FAILED
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.prison.PrisonSearchApiClient
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.BookingHdcStatus
import java.time.LocalDate

@Service
class HdcStatusService(
  private val prisonSearchApiClient: PrisonSearchApiClient,
) {

  private val log = LoggerFactory.getLogger(this::class.java)

  private fun LicenceData?.isNonRelease(): Boolean = this?.approval?.release?.decision == Decision.NO ||
    this?.eligibility?.isNonRelease() == true

  private fun Eligibility.isNonRelease(): Boolean = excluded?.decision == Decision.YES ||
    (crdTime?.decision == Decision.YES && crdTime.dmApproval == Decision.NO) ||
    !(suitability?.decision == Decision.NO || exceptionalCircumstances?.decision == Decision.YES)

  fun getForBookingV1(bookingId: Long, licence: Licence): HdcStatus = getForBookingIdsV1(listOf(bookingId), listOf(licence)).first().status

  fun getForBookingIdsV1(
    bookingIds: List<Long>,
    licences: List<Licence>,
  ): List<BookingHdcStatus> {
    val licencesByBookingId = licences.associateBy { it.bookingId }

    val prisonersById = prisonSearchApiClient
      .getPrisonersByBookingIds(bookingIds)
      .associateBy { it.bookingId.toLong() }

    return buildList {
      bookingIds.forEach { id ->
        val prisoner = prisonersById[id]
        val licence = licencesByBookingId[id]

        add(
          BookingHdcStatus(
            bookingId = id,
            status = determineHdcStatusV1(
              prisoner?.homeDetentionCurfewEligibilityDate,
              licence?.licence,
              licence?.stage,
            ),
          ),
        )
      }
    }
  }

  fun determineHdcStatusV1(
    hdced: LocalDate?,
    licenceData: LicenceData?,
    hdcStage: HdcStage?,
  ): HdcStatus = when {
    hdcStage == null || hdcStage == ELIGIBILITY -> NOT_STARTED
    hdced == null || licenceData?.isNonRelease() == true -> NOT_A_HDC_RELEASE
    hdcStage == PROCESSING_RO -> ELIGIBILITY_CHECKS_COMPLETE
    licenceData?.approval?.release?.decision == Decision.YES -> APPROVED
    else -> RISK_CHECKS_COMPLETE
  }

  fun getForBooking(bookingId: Long, licence: Licence): HdcStatus = getForBookingIds(listOf(bookingId), listOf(licence)).first().status

  fun getForBookingIds(
    bookingIds: List<Long>,
    licences: List<Licence>,
  ): List<BookingHdcStatus> {
    val licencesByBookingId = licences.associateBy { it.bookingId }

    val prisonersById = prisonSearchApiClient
      .getPrisonersByBookingIds(bookingIds)
      .associateBy { it.bookingId.toLong() }

    return buildList {
      bookingIds.forEach { id ->
        val prisoner = prisonersById[id]
        val licence = licencesByBookingId[id]

        add(
          BookingHdcStatus(
            bookingId = id,
            status = determineHdcStatus(
              prisoner?.homeDetentionCurfewEligibilityDate,
              licence?.licence,
              licence?.stage,
            ),
            pauseReasonType = determinePauseType(licence?.licence),
          ),
        )
      }
    }
  }

  fun determineHdcStatus(
    hdced: LocalDate?,
    licenceData: LicenceData?,
    hdcStage: HdcStage?,
  ): HdcStatus {
    log.debug("Determining HDC status for hdced: {}, hdcStage: {}", hdced, hdcStage)

    return when {
      hdcStage == null || hdcStage in setOf(ELIGIBILITY, PROCESSING_RO) -> UNDETERMINED
      hdced == null || licenceData?.isNonRelease() == true -> NOT_A_HDC_RELEASE
      isPaused(licenceData) -> PAUSED
      licenceData?.approval?.release?.decision == Decision.YES -> APPROVED
      isRiskChecksComplete(licenceData) -> RISK_CHECKS_COMPLETE
      else -> {
        log.error("Unexpected hdcStage: $hdcStage")
        throw IllegalStateException("Unexpected hdcStage: $hdcStage")
      }
    }
  }

  fun isPaused(licenceData: LicenceData?): Boolean = determinePauseType(licenceData) != null

  fun determinePauseType(licenceData: LicenceData?): PauseReasonType? = when {
    isRiskChecksFailed(licenceData) -> RISK_CHECKS_FAILED
    isAddressWithdrawn(licenceData) -> ADDRESS_WITHDRAWN
    isPostponed(licenceData) -> POSTPONED
    else -> null
  }

  private fun isPostponed(licenceData: LicenceData?): Boolean = licenceData?.finalChecks?.postpone?.decision == Decision.YES

  private fun isAddressWithdrawn(licenceData: LicenceData?): Boolean = isProposedAddressWithdrawn(licenceData?.proposedAddress) ||
    isCas2RequestWithdrawn(licenceData)

  private fun isProposedAddressWithdrawn(proposedAddress: ProposedAddress?): Boolean = proposedAddress?.curfewAddress == null &&
    proposedAddress?.rejections
      ?.lastOrNull()
      ?.withdrawalReason in setOf(
      "withdrawAddress",
      "withdrawConsent",
    )

  /**
   * Logic added from getBassWithdrawalState in licenses services
   */
  fun isCas2RequestWithdrawn(licence: LicenceData?): Boolean {
    if (licence == null) return false
    // If the area check is complete, not withdrawn.
    if (isBassAreaCheckDone(licence)) return false

    // If the request is in progress/complete, not withdrawn.
    if (isBassRequestStartedOrDone(licence)) return false

    // Withdrawn when the latest rejection has a withdrawal value.
    return licence.bassRejections.orEmpty().lastOrNull()?.withdrawal != null
  }

  /**
   * Logic added from getBassAreaState in licenses services
   */
  private fun isBassAreaCheckDone(licence: LicenceData): Boolean {
    val bassRequest = licence.bassReferral?.bassRequest
    val areaCheck = licence.bassReferral?.bassAreaCheck

    // specificArea = NO uses "seen" flag only.
    if (bassRequest?.specificArea == Decision.NO) {
      return !areaCheck?.bassAreaCheckSeen.isNullOrBlank()
    }

    // No suitability answer (not started).
    if (areaCheck?.bassAreaSuitable == null) return false

    // "Not suitable" requires a reason.
    if (areaCheck.bassAreaSuitable == Decision.NO && areaCheck.bassAreaReason.isNullOrBlank()) {
      return false
    }

    return true
  }

  /**
   * Logic added from  getBassRequestState in licenses services
   */
  private fun isBassRequestStartedOrDone(licence: LicenceData): Boolean {
    val bassRequest = licence.bassReferral?.bassRequest
    val bassRequested = bassRequest?.bassRequested
    val addressProposed = licence.proposedAddress?.addressProposed?.decision

    // Referral only when CAS2 requested and no proposed address.
    val bassReferralNeeded = bassRequested == Decision.YES && addressProposed == Decision.NO

    // Area details required unless specificArea is explicitly NO.
    val areaMustBeSpecified = bassRequest?.specificArea != Decision.NO

    if (bassReferralNeeded && areaMustBeSpecified) {
      // Specific area for town or county entered, therefore, started or done.
      return !bassRequest.proposedTown.isNullOrBlank() || !bassRequest.proposedCounty.isNullOrBlank()
    }

    // Otherwise complete once bassRequested is answered.
    return bassRequested != null
  }

  private fun isRiskChecksFailed(licence: LicenceData?): Boolean {
    // No data means no failure can be determined
    if (licence == null) return false

    // Risk checks fail if either risk-management suitability fails or address review fails
    return isRiskManagementFailed(licence) || isAddressChecksFailed(licence)
  }

  private fun isRiskManagementFailed(licence: LicenceData): Boolean {
    // Risk failure comes from unsuitable address answers in risk management
    return when (val rm = licence.risk?.riskManagement) {
      is RiskManagementV1, is RiskManagementV2 -> isNo(proposedAddressSuitableAnswer(rm))
      is RiskManagementV3 ->
        // v3 also fails if offender cannot be managed safely in the community
        anyNo(rm.proposedAddressSuitable, rm.manageInTheCommunity)
      null -> false
    }
  }

  private fun isAddressChecksFailed(licence: LicenceData): Boolean {
    // If approved premises is required, curfew address review is not used as a failure route
    return if (isApprovedPremisesRequired(licence)) false else isCurfewAddressReviewFailed(licence)
  }

  private fun isCurfewAddressReviewFailed(licence: LicenceData): Boolean {
    // Any explicit "No" on these answers is treated as an address review failure
    val review = licence.curfew?.curfewAddressReview ?: return false
    val consentNo = isNo(consentAnswer(review))
    val electricityNo = isNo(electricityAnswer(review))
    return consentNo || electricityNo
  }

  private fun isRiskChecksComplete(licence: LicenceData?): Boolean {
    // COM has to complete risk checks before OMU can move forward
    if (licence == null) return false

    // If approved premises is required, address check is approvedPremises address completion (not curfew review)
    val approvedPremisesRequired = isApprovedPremisesRequired(licence)
    val riskManagementComplete = isRiskManagementComplete(licence)

    // Address checks are complete via one route only: AP address OR curfew address review
    val addressChecksComplete =
      if (approvedPremisesRequired) {
        isApprovedPremisesAddressComplete(licence)
      } else {
        isCurfewAddressReviewComplete(licence)
      }

    // Both parts must be complete before COM can effectively hand back to OMU
    return riskManagementComplete && addressChecksComplete
  }

  private fun isRiskManagementComplete(licence: LicenceData): Boolean {
    val rm = licence.risk?.riskManagement ?: return false
    val bassRequested = licence.bassReferral?.bassRequest?.bassRequested == Decision.YES

    return when (rm) {
      is RiskManagementV1 -> {
        // v1 is complete when core answers are present
        allAnswered(rm.planningActions, rm.awaitingInformation, rm.proposedAddressSuitable)
      }

      is RiskManagementV2 -> {
        // v2 normal path: mandatory address checks considered
        val answersComplete = allAnswered(rm.awaitingOtherInformation, rm.proposedAddressSuitable)
        val corePath = isYes(rm.hasConsideredChecks) && answersComplete
        // v2 exception: checks not considered is allowed only when CAS2 was requested
        val bassExceptionPath = isNo(rm.hasConsideredChecks) && answersComplete && bassRequested
        corePath || bassExceptionPath
      }

      is RiskManagementV3 -> {
        // v3 adds community-manageability and consultation questions
        isYes(rm.hasConsideredChecks) &&
          allAnswered(rm.awaitingOtherInformation, rm.proposedAddressSuitable, rm.manageInTheCommunity, rm.pomConsultation) &&
          ( // If mental health plan is needed, prison healthcare consultation must also be answered
            isNo(rm.mentalHealthPlan) || (allAnswered(rm.mentalHealthPlan, rm.prisonHealthcareConsultation))
            )
      }
    }
  }

  private fun isApprovedPremisesAddressComplete(licence: LicenceData): Boolean {
    // AP address can come from curfew AP or CAS2 AP depending on route
    val fromCas2Route = licence.bassReferral?.bassAreaCheck?.approvedPremisesRequiredYesNo == Decision.YES
    val addr = if (fromCas2Route) licence.bassReferral.approvedPremisesAddress else licence.curfew?.approvedPremisesAddress

    // OMU/COM treat AP address task as complete when required address fields are filled
    return !addr?.addressLine1.isNullOrBlank() &&
      !addr.addressTown.isNullOrBlank() &&
      !addr.postCode.isNullOrBlank()
  }

  private fun isCurfewAddressReviewComplete(licence: LicenceData): Boolean {
    val review = licence.curfew?.curfewAddressReview ?: return false

    // Electricity answer is always required
    val electricityAnswered = isAnswered(electricityAnswer(review))

    val offenderIsMainOccupier = licence.proposedAddress?.curfewAddress?.occupier?.isOffender == "Yes"

    return if (offenderIsMainOccupier) {
      // If offender is main occupier, consent question is not required for completion
      electricityAnswered
    } else {
      // Otherwise consent (v1 or v2 field) + electricity are required
      val consentAnswered = isAnswered(consentAnswer(review))
      consentAnswered && electricityAnswered
    }
  }

  private fun isApprovedPremisesRequired(licence: LicenceData): Boolean = licence.curfew?.approvedPremises?.required == Decision.YES ||
    licence.bassReferral?.bassAreaCheck?.approvedPremisesRequiredYesNo == Decision.YES

  private fun proposedAddressSuitableAnswer(riskManagement: RiskManagement): String? = when (riskManagement) {
    is RiskManagementV1 -> riskManagement.proposedAddressSuitable
    is RiskManagementV2 -> riskManagement.proposedAddressSuitable
    is RiskManagementV3 -> riskManagement.proposedAddressSuitable
  }

  private fun consentAnswer(review: AddressReview): String? = when (review) {
    is AddressReviewV1 -> review.consent
    is AddressReviewV2 -> review.consentHavingSpoken
  }

  private fun electricityAnswer(review: AddressReview): String? = when (review) {
    is AddressReviewV1 -> review.electricity
    is AddressReviewV2 -> review.electricity
  }

  private fun isNo(value: String?): Boolean = value?.equals("No", ignoreCase = true) == true
  private fun anyNo(vararg values: String?): Boolean = values.any { isNo(it) }
  private fun isYes(value: String?): Boolean = value?.equals("Yes", ignoreCase = true) == true
  private fun isAnswered(value: String?) = isYes(value) || isNo(value)
  private fun allAnswered(vararg values: String?) = values.all { isAnswered(it) }
}
