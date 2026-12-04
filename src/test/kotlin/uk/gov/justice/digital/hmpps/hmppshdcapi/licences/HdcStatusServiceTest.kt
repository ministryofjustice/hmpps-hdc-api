package uk.gov.justice.digital.hmpps.hmppshdcapi.licences

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.TestData.aPreferredAddressLicence
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.TestData.prisoner
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.prison.PrisonSearchApiClient
import java.time.LocalDate

class HdcStatusServiceTest {
  private val prisonSearchApiClient = mock<PrisonSearchApiClient>()
  private val service = HdcStatusService(prisonSearchApiClient)
  private val hdced = LocalDate.of(2026, 1, 1)
  private val licenceData = requireNotNull(aPreferredAddressLicence().licence).copy(
    approval = null,
    risk = Risk(
      riskManagement = RiskManagementV3(
        version = "3",
        hasConsideredChecks = "Yes",
        awaitingOtherInformation = "Yes",
        proposedAddressSuitable = "Yes",
        manageInTheCommunity = "Yes",
        pomConsultation = "Yes",
        mentalHealthPlan = "No",
      ),
    ),
    curfew = requireNotNull(aPreferredAddressLicence().licence?.curfew).copy(
      curfewAddressReview = AddressReviewV2(
        version = "2",
        consentHavingSpoken = "Yes",
        electricity = "Yes",
      ),
    ),
  )

  @Test
  fun `should return APPROVED when HDC release is approved`() {
    // Given
    val data = licenceData.copy(approval = releaseDecision(Decision.YES))

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.APPROVED)
  }

  @Test
  fun `should return NOT_A_HDC_RELEASE when hdced is null regardless of approval`() {
    // Given
    val data = licenceData.copy(approval = releaseDecision(Decision.YES))

    // When
    val result = service.determineHdcStatus(null, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should return NOT_A_HDC_RELEASE when release is rejected`() {
    // Given
    val data = licenceData.copy(approval = releaseDecision(Decision.NO))

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should not pause solely for final checks refusal`() {
    // Given
    val data = licenceData.copy(
      finalChecks = FinalChecks(refusal = Refusal(Decision.YES, reason = "addressUnsuitable")),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should not pause when opted out`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(optOut = DecisionMade(Decision.YES)),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should use stage based status when opted back in`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(optOut = DecisionMade(Decision.NO)),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
  }

  @Test
  fun `approval should take precedence over non-pausing flags`() {
    // Given
    val data = licenceData.copy(
      approval = releaseDecision(Decision.YES),
      finalChecks = FinalChecks(refusal = Refusal(Decision.YES, reason = "addressUnsuitable")),
      proposedAddress = ProposedAddress(optOut = DecisionMade(Decision.YES)),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.APPROVED)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should use stage based status when refusal is no or undecided`() {
    // Given
    val data = licenceData.copy(
      approval = releaseDecision(null),
      finalChecks = FinalChecks(refusal = Refusal(Decision.NO, reason = null)),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
  }

  @Test
  fun `should return PAUSED for postponed cases`() {
    // Given
    val data = licenceData.copy(
      finalChecks = FinalChecks(postpone = Postpone("1", Decision.YES, "awaitingInformation")),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.PAUSED)
  }

  @Test
  fun `should return PAUSED when risk checks fail`() {
    // Given
    val data = licenceData.copy(
      risk = Risk(
        riskManagement = RiskManagementV3(
          version = "3",
          hasConsideredChecks = "Yes",
          awaitingOtherInformation = "Yes",
          proposedAddressSuitable = "No",
          manageInTheCommunity = "Yes",
          pomConsultation = "Yes",
          mentalHealthPlan = "No",
        ),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.PAUSED)
    assertThat(service.determinePauseType(data)).isEqualTo(PauseReasonType.RISK_CHECKS_FAILED)
  }

  @Test
  fun `should not return pause reason when refusal reason is not mapped`() {
    // Given
    val data = licenceData.copy(
      finalChecks = FinalChecks(refusal = Refusal(Decision.YES, reason = "outOfTime")),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should return PAUSED when current curfew address is empty and rejected addresses exist`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(
        rejections = listOf(
          Rejection(
            address = null,
            withdrawalReason = "withdrawAddress",
          ),
        ),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.PAUSED)
    assertThat(service.determinePauseType(data)).isEqualTo(PauseReasonType.ADDRESS_WITHDRAWN)
  }

  @Test
  fun `should not return ADDRESS_WITHDRAWN when current curfew address exists and rejected addresses exist`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(
        curfewAddress = CurfewAddress(
          addressLine1 = "1 Test Street",
          addressTown = "Town",
          postCode = "AA1 1AA",
        ),
        rejections = listOf(
          Rejection(
            address = null,
            withdrawalReason = "Address withdrawn",
          ),
        ),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should ignore historical rejected cas2 withdrawal`() {
    // Given
    val data = licenceData.copy(
      bassRejections = listOf(
        RejectedCas2Referral(
          withdrawal = Withdrawal.REQUEST,
        ),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should return PAUSED with ADDRESS_WITHDRAWN when latest cas2 rejection is withdrawn and no area check or request progress`() {
    // Given
    val data = licenceData.copy(
      bassReferral = CurrentCas2Referral(bassRequest = Cas2Request(bassRequested = null)),
      bassRejections = listOf(
        RejectedCas2Referral(withdrawal = Withdrawal.REQUEST),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.PAUSED)
    assertThat(service.determinePauseType(data)).isEqualTo(PauseReasonType.ADDRESS_WITHDRAWN)
  }

  @Test
  fun `should not return ADDRESS_WITHDRAWN when area check is complete for specific area no`() {
    // Given
    val data = licenceData.copy(
      bassReferral = CurrentCas2Referral(
        bassRequest = Cas2Request(bassRequested = Decision.YES, specificArea = Decision.NO),
        bassAreaCheck = Cas2AreaCheck(
          approvedPremisesRequiredYesNo = null,
          bassAreaCheckSeen = "seen",
        ),
      ),
      bassRejections = listOf(
        RejectedCas2Referral(withdrawal = Withdrawal.REQUEST),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should not return ADDRESS_WITHDRAWN when request has started with proposed town`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(addressProposed = DecisionMade(Decision.NO)),
      bassReferral = CurrentCas2Referral(
        bassRequest = Cas2Request(
          bassRequested = Decision.YES,
          specificArea = Decision.YES,
          proposedTown = "Leeds",
        ),
      ),
      bassRejections = listOf(
        RejectedCas2Referral(withdrawal = Withdrawal.REQUEST),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `should return ADDRESS_WITHDRAWN when withdrawal reason is withdrawConsent`() {
    // Given
    val data = licenceData.copy(
      proposedAddress = ProposedAddress(
        rejections = listOf(
          Rejection(
            address = null,
            withdrawalReason = "withdrawConsent",
          ),
        ),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.PAUSED)
    assertThat(service.determinePauseType(data)).isEqualTo(PauseReasonType.ADDRESS_WITHDRAWN)
  }

  @ParameterizedTest
  @CsvSource(
    "Yes, NOT_A_HDC_RELEASE",
    "No, RISK_CHECKS_COMPLETE",
    ", RISK_CHECKS_COMPLETE",
  )
  fun `should handle exclusion decision`(decision: String?, expected: HdcStatus) {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        excluded = Excluded(decision.toDecision()),
        suitability = Suitability(Decision.NO),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(expected)
  }

  @ParameterizedTest
  @CsvSource(
    "Yes, Yes, RISK_CHECKS_COMPLETE",
    "Yes, No, NOT_A_HDC_RELEASE",
    "Yes, , RISK_CHECKS_COMPLETE",
    "No, Yes, RISK_CHECKS_COMPLETE",
    "No, No, RISK_CHECKS_COMPLETE",
    "No, , RISK_CHECKS_COMPLETE",
    ", Yes, RISK_CHECKS_COMPLETE",
    ", No, RISK_CHECKS_COMPLETE",
    ", , RISK_CHECKS_COMPLETE",
  )
  fun `should handle insufficient time and decision maker approval`(
    decision: String?,
    dmApproval: String?,
    expected: HdcStatus,
  ) {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        crdTime = CrdTime(decision.toDecision(), dmApproval.toDecision()),
        suitability = Suitability(Decision.NO),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(expected)
  }

  @ParameterizedTest
  @CsvSource(
    "No, No, RISK_CHECKS_COMPLETE",
    "No, Yes, RISK_CHECKS_COMPLETE",
    "No, , RISK_CHECKS_COMPLETE",
    "Yes, No, NOT_A_HDC_RELEASE",
    "Yes, Yes, RISK_CHECKS_COMPLETE",
    "Yes, , NOT_A_HDC_RELEASE",
    ", , NOT_A_HDC_RELEASE",
    ", Yes, RISK_CHECKS_COMPLETE",
    ", No, NOT_A_HDC_RELEASE",
  )
  fun `should handle suitability and exceptional circumstances decisions`(
    suitability: String?,
    exceptionalCircumstances: String?,
    expected: HdcStatus,
  ) {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        suitability = Suitability(suitability.toDecision()),
        exceptionalCircumstances = DecisionMade(exceptionalCircumstances.toDecision()),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(expected)
  }

  @Test
  fun `should return non release when exceptional circumstances decision is missing`() {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(suitability = Suitability(Decision.YES)),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should return non release when suitability and exceptional circumstances are missing`() {
    // Given
    val data = licenceData.copy(eligibility = Eligibility())

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should not return pause reason for eligibility non release`() {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        excluded = Excluded(Decision.YES),
        suitability = Suitability(Decision.NO),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
    assertThat(service.determinePauseType(data)).isNull()
  }

  @Test
  fun `exception approvals should not override exclusion`() {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        excluded = Excluded(Decision.YES),
        suitability = Suitability(Decision.YES),
        exceptionalCircumstances = DecisionMade(Decision.YES),
        crdTime = CrdTime(Decision.YES, dmApproval = Decision.YES),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should allow eligibility checks to progress with both exception approvals`() {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        excluded = Excluded(Decision.NO),
        suitability = Suitability(Decision.YES),
        exceptionalCircumstances = DecisionMade(Decision.YES),
        crdTime = CrdTime(Decision.YES, dmApproval = Decision.YES),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.RISK_CHECKS_COMPLETE)
  }

  @Test
  fun `eligibility non release decisions should take precedence over approval`() {
    // Given
    val data = licenceData.copy(
      approval = releaseDecision(Decision.YES),
      eligibility = Eligibility(
        excluded = Excluded(Decision.YES),
        suitability = Suitability(Decision.YES),
        crdTime = CrdTime(Decision.YES),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `dm approval should not override non release decision`() {
    // Given
    val data = licenceData.copy(
      eligibility = Eligibility(
        crdTime = CrdTime(Decision.YES, dmApproval = Decision.NO),
      ),
    )

    // When
    val result = service.determineHdcStatus(hdced, data, HdcStage.PROCESSING_CA)

    // Then
    assertThat(result).isEqualTo(HdcStatus.NOT_A_HDC_RELEASE)
  }

  @Test
  fun `should return UNDETERMINED when stage is null`() {
    // Given
    val licence = null

    // When
    val result = service.determineHdcStatus(hdced, licence, null)

    // Then
    assertThat(result).isEqualTo(HdcStatus.UNDETERMINED)
  }

  @ParameterizedTest
  @CsvSource(
    "ELIGIBILITY, UNDETERMINED",
    "PROCESSING_RO, UNDETERMINED",
    "PROCESSING_CA, RISK_CHECKS_COMPLETE",
    "APPROVAL, RISK_CHECKS_COMPLETE",
    "MODIFIED, RISK_CHECKS_COMPLETE",
  )
  fun `should use stage based status without an approval decision`(
    stage: HdcStage,
    status: HdcStatus,
  ) {
    // Given
    val data = licenceData

    // When
    val resultWithLicence = service.determineHdcStatus(hdced, data, stage)
    val resultWithoutLicence = runCatching { service.determineHdcStatus(hdced, null, stage) }

    // Then
    assertThat(resultWithLicence).isEqualTo(status)
    when (stage) {
      HdcStage.ELIGIBILITY, HdcStage.PROCESSING_RO -> assertThat(resultWithoutLicence.getOrNull()).isEqualTo(status)
      else -> assertThrows<IllegalStateException> { resultWithoutLicence.getOrThrow() }
    }
  }

  @Test
  fun `should calculate bulk statuses using supplied licences and a single prisoner search`() {
    // Given
    val bookingIds = listOf(1L, 2L, 3L, 4L, 5L, 6L)

    whenever(prisonSearchApiClient.getPrisonersByBookingIds(bookingIds)).thenReturn(
      bookingIds.dropLast(1).reversed().map {
        prisoner().copy(
          bookingId = it.toString(),
          homeDetentionCurfewEligibilityDate = hdced,
        )
      },
    )

    val licences = listOf(
      licence(2L, licenceData.copy(proposedAddress = ProposedAddress(optOut = DecisionMade(Decision.YES))), HdcStage.PROCESSING_CA),
      licence(1L, licenceData.copy(approval = releaseDecision(Decision.YES)), HdcStage.PROCESSING_CA),
      licence(3L, licenceData.copy(proposedAddress = ProposedAddress(optOut = DecisionMade(Decision.NO))), HdcStage.PROCESSING_CA),
      licence(5L, null),
      licence(6L, licenceData.copy(approval = releaseDecision(Decision.YES)), HdcStage.PROCESSING_CA),
    )

    // When
    val result = service.getForBookingIds(bookingIds, licences)

    // Then
    assertThat(result.map { it.bookingId }).containsExactlyElementsOf(bookingIds)
    assertThat(result.map { it.status }).containsExactly(
      HdcStatus.APPROVED,
      HdcStatus.RISK_CHECKS_COMPLETE,
      HdcStatus.RISK_CHECKS_COMPLETE,
      HdcStatus.UNDETERMINED,
      HdcStatus.UNDETERMINED,
      HdcStatus.NOT_A_HDC_RELEASE,
    )
    assertThat(result.map { it.pauseReasonType }).containsExactly(
      null,
      null,
      null,
      null,
      null,
      null,
    )

    verify(prisonSearchApiClient).getPrisonersByBookingIds(bookingIds)
    verifyNoMoreInteractions(prisonSearchApiClient)
  }

  @Test
  fun `should calculate single booking status from supplied licence`() {
    // Given
    whenever(prisonSearchApiClient.getPrisonersByBookingIds(listOf(1L))).thenReturn(
      listOf(
        prisoner().copy(
          bookingId = "1",
          homeDetentionCurfewEligibilityDate = hdced,
        ),
      ),
    )

    val licence = licence(
      1L,
      licenceData.copy(approval = releaseDecision(Decision.YES)),
      HdcStage.PROCESSING_CA,
    )

    // When
    val result = service.getForBooking(1L, licence)

    // Then
    assertThat(result).isEqualTo(HdcStatus.APPROVED)
  }

  private fun String?.toDecision(): Decision? = this?.let { Decision.valueOf(it.uppercase()) }

  private fun releaseDecision(decision: Decision?) = Approval(release = Release(decision, decisionMaker = null, reasonForDecision = null))

  private fun licence(bookingId: Long, data: LicenceData?, licenceStage: HdcStage = HdcStage.PROCESSING_RO): Licence = mock {
    on { this.bookingId }.thenReturn(bookingId)
    on { stage }.thenReturn(licenceStage)
    on { licence }.thenReturn(data)
  }
}
