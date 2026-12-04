package uk.gov.justice.digital.hmpps.hmppshdcapi.integration

import com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.groups.Tuple
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.jdbc.Sql
import uk.gov.justice.digital.hmpps.hmppshdcapi.config.ErrorResponse
import uk.gov.justice.digital.hmpps.hmppshdcapi.integration.base.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.hmppshdcapi.integration.wiremock.PrisonApiMockServer
import uk.gov.justice.digital.hmpps.hmppshdcapi.integration.wiremock.PrisonerSearchMockServer
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.HdcStatus
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.PauseReasonType
import uk.gov.justice.digital.hmpps.hmppshdcapi.licences.prison.Prisoner
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.AddressType
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.BookingHdcStatus
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.CurfewAddress
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.FirstNight
import uk.gov.justice.digital.hmpps.hmppshdcapi.model.HdcLicence
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class LicenceServiceTest : SqsIntegrationTestBase() {

  @AfterEach
  fun `should not call NOMIS to determine HDC status`() {
    prisonApiMockServer.verify(0, anyRequestedFor(anyUrl()))
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Retrieve licence with an approved preferred address`() {
    // Given
    stubPrisoners(12345L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/12345")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.APPROVED)
    assertThat(result?.pauseReasonType).isNull()
    assertThat(result?.curfewAddress).isEqualTo(
      CurfewAddress(
        "1 Test Street",
        "Test Area",
        "Test Town",
        null,
        "T33 3ST",
        AddressType.CAS_1_APPROVED_PREMISES,
      ),
    )
    assertThat(result?.proposeAddressType).isEqualTo(AddressType.CAS_1_APPROVED_PREMISES)
    assertThat(result?.firstNightCurfewHours).isEqualTo(
      FirstNight(
        LocalTime.of(15, 0),
        LocalTime.of(7, 0),
      ),
    )
    assertThat(result?.curfewTimes?.size).isEqualTo(7)
    assertThat(result?.curfewTimes)
      .extracting<Tuple> {
        Tuple.tuple(
          it?.fromDay,
          it?.fromTime,
          it?.untilDay,
          it?.untilTime,
        )
      }
      .contains(
        Tuple.tuple(DayOfWeek.MONDAY, LocalTime.of(19, 0), DayOfWeek.TUESDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.TUESDAY, LocalTime.of(19, 0), DayOfWeek.WEDNESDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.WEDNESDAY, LocalTime.of(19, 0), DayOfWeek.THURSDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.THURSDAY, LocalTime.of(19, 0), DayOfWeek.FRIDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.FRIDAY, LocalTime.of(19, 0), DayOfWeek.SATURDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.SATURDAY, LocalTime.of(19, 0), DayOfWeek.SUNDAY, LocalTime.of(7, 0)),
        Tuple.tuple(DayOfWeek.SUNDAY, LocalTime.of(19, 0), DayOfWeek.MONDAY, LocalTime.of(7, 0)),
      )
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Retrieve licence with an approved CAS2 address`() {
    // Given
    stubPrisoners(43210L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/43210")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result?.pauseReasonType).isNull()
    assertThat(result?.curfewAddress).isEqualTo(
      CurfewAddress(
        "2 Test Road",
        null,
        "Another Town",
        null,
        "TS7 7TS",
        AddressType.CAS_1_APPROVED_PREMISES,
      ),
    )
    assertThat(result?.proposeAddressType).isEqualTo(AddressType.CAS_1_APPROVED_PREMISES)
    assertThat(result?.firstNightCurfewHours).isEqualTo(
      FirstNight(
        LocalTime.of(15, 0),
        LocalTime.of(7, 0),
      ),
    )
    assertThat(result?.curfewTimes?.size).isEqualTo(7)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Retrieve licence with cas2 address`() {
    // Given
    stubPrisoners(98765L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/98765")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result?.pauseReasonType).isNull()
    assertThat(result?.curfewAddress).isEqualTo(
      CurfewAddress(
        "100 CAS2 Street",
        "The Avenue",
        "Test City",
        null,
        "TS12 TST",
        AddressType.CAS_2,
      ),
    )
    assertThat(result?.proposeAddressType).isEqualTo(AddressType.CAS_2)
    assertThat(result?.firstNightCurfewHours).isEqualTo(
      FirstNight(
        LocalTime.of(15, 0),
        LocalTime.of(7, 0),
      ),
    )
    assertThat(result?.curfewTimes?.size).isEqualTo(7)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Retrieve licence with preferred address`() {
    // Given
    stubPrisoners(54321L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/54321")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result?.pauseReasonType).isNull()
    assertThat(result?.curfewAddress).isEqualTo(
      CurfewAddress(
        "123 Approved Premises Street 2",
        "Off Test Place",
        "Test City",
        null,
        "TST1 1TS",
        AddressType.RESIDENTIAL,
      ),
    )
    assertThat(result?.proposeAddressType).isEqualTo(AddressType.RESIDENTIAL)
    assertThat(result?.firstNightCurfewHours).isEqualTo(
      FirstNight(
        LocalTime.of(15, 0),
        LocalTime.of(7, 0),
      ),
    )
    assertThat(result?.curfewTimes?.size).isEqualTo(7)
  }

  @Test
  fun `Get forbidden (403) when incorrect roles are supplied`() {
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/12345")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_VERY_WRONG")))
      .exchange()
      .expectStatus().isEqualTo(HttpStatus.FORBIDDEN.value())
      .expectBody(ErrorResponse::class.java)
      .returnResult().responseBody

    assertThat(result?.userMessage).contains("Access Denied")
  }

  @Test
  fun `Unauthorized (401) when no token is supplied`() {
    webTestClient.get()
      .uri("/licence/v2/hdc/12345")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED.value())
  }

  @Test
  fun `Get not found (404) when no licence is found`() {
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/11111")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isEqualTo(HttpStatus.NOT_FOUND.value())
      .expectBody(ErrorResponse::class.java)
      .returnResult().responseBody

    assertThat(result?.userMessage).isEqualTo("Data not found: No licence found for booking id 11111")
  }

  @Test
  fun `Get not found (404) when no licence data is found`() {
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/22222")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isEqualTo(HttpStatus.NOT_FOUND.value())
      .expectBody(ErrorResponse::class.java)
      .returnResult().responseBody

    assertThat(result?.userMessage).isEqualTo("Data not found: No licence data found for booking id 22222")
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Bulk HDC statuses returns statuses for all available booking ids`() {
    // Given
    val requestBody = listOf(12345L, 54321L, 98765L)

    prisonerSearchMockServer.stubSearchPrisonersByBookingIdsList(requestBody)

    // When
    val result = webTestClient.post()
      .uri("/licence/v2/hdc/status")
      .contentType(MediaType.APPLICATION_JSON)
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .bodyValue(requestBody)
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBodyList(BookingHdcStatus::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result.size).isEqualTo(3)

    val mapById = result.associateBy { it.bookingId }
    assertThat(mapById[12345L]?.status).isEqualTo(HdcStatus.APPROVED)
    assertThat(mapById[54321L]?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(mapById[98765L]?.status).isEqualTo(HdcStatus.UNDETERMINED)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Bulk HDC statuses should not omit booking ids with no licence data`() {
    // Given
    val requestBody = listOf(12345L, 11111L)

    prisonerSearchMockServer.stubSearchPrisonersByBookingIdsList(listOf(requestBody.first()))

    // When
    val result = webTestClient.post()
      .uri("/licence/v2/hdc/status")
      .contentType(MediaType.APPLICATION_JSON)
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .bodyValue(requestBody)
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBodyList(BookingHdcStatus::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result.size).isEqualTo(2)
    assertThat(result.first()?.bookingId).isEqualTo(12345L)
    assertThat(result.first()?.status).isEqualTo(HdcStatus.APPROVED)
    assertThat(result.last()?.bookingId).isEqualTo(11111L)
    assertThat(result.last()?.status).isEqualTo(HdcStatus.UNDETERMINED)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Bulk HDC statuses v1 returns legacy status values`() {
    // Given
    val requestBody = listOf(43210L)

    prisonerSearchMockServer.stubSearchPrisonersByBookingIdsList(requestBody)

    // When
    val result = webTestClient.post()
      .uri("/licence/hdc/status")
      .contentType(MediaType.APPLICATION_JSON)
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .bodyValue(requestBody)
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBodyList(BookingHdcStatus::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).hasSize(1)
    assertThat(result.first().status).isEqualTo(HdcStatus.ELIGIBILITY_CHECKS_COMPLETE)
    assertThat(result.first().pauseReasonType).isNull()
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
    "classpath:test_data/hdc-licence-status-opt-out.sql",
  )
  fun `Bulk HDC status does not set pause reason for opt out`() {
    // Given
    prisonerSearchMockServer.stubSearchPrisonersByBookingIdsList(listOf(43210L))

    // When
    val result = webTestClient.post()
      .uri("/licence/v2/hdc/status")
      .contentType(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .bodyValue(listOf(43210L))
      .exchange()
      .expectStatus().isOk
      .expectBodyList(BookingHdcStatus::class.java)
      .returnResult()
      .responseBody

    // Then
    assertThat(result).hasSize(1)
    assertThat(result.first().status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result.first().pauseReasonType).isNull()
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
    "classpath:test_data/hdc-licence-status-postponed.sql",
  )
  fun `Bulk HDC status reflects opt in despite stale NOMIS opt out and postponement`() {
    // Given
    prisonApiMockServer.getHdcStatuses(listOf(43210L to "OPT_OUT OTH"))
    prisonerSearchMockServer.stubSearchPrisonersByBookingIdsList(listOf(43210L))

    // When / Then
    webTestClient.post()
      .uri("/licence/v2/hdc/status")
      .contentType(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .bodyValue(listOf(43210L))
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$[0].status").isEqualTo("UNDETERMINED")
      .jsonPath("$[0].pauseReasonType").isEqualTo("POSTPONED")
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
    "classpath:test_data/hdc-licence-status-opt-out.sql",
  )
  fun `Retrieve licence does not include pause type for opt out`() {
    // Given
    stubPrisoners(43210L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/43210")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result?.pauseReasonType).isNull()
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
    "classpath:test_data/hdc-licence-status-postponed.sql",
  )
  fun `Retrieve licence includes pause type when risk checks postponed`() {
    // Given
    stubPrisoners(43210L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/43210")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(result?.pauseReasonType).isEqualTo(PauseReasonType.POSTPONED)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
    "classpath:test_data/hdc-licence-status-refused.sql",
  )
  fun `Retrieve licence includes pause type when risk checks failed`() {
    // Given
    stubPrisoners(43210L)

    // When
    val result = webTestClient.get()
      .uri("/licence/v2/hdc/43210")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()

    // Then
    val licenceRsp = result.expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    assertThat(licenceRsp).isNotNull
    assertThat(licenceRsp?.status).isEqualTo(HdcStatus.UNDETERMINED)
    assertThat(licenceRsp?.pauseReasonType).isEqualTo(PauseReasonType.RISK_CHECKS_FAILED)
  }

  @Test
  @Sql(
    "classpath:test_data/reset.sql",
    "classpath:test_data/hdc-licences.sql",
  )
  fun `Retrieve licence v1 returns legacy status values`() {
    // Given
    stubPrisoners(43210L)

    // When
    val result = webTestClient.get()
      .uri("/licence/hdc/43210")
      .accept(MediaType.APPLICATION_JSON)
      .headers(setAuthorisation(roles = listOf("ROLE_HDC_ADMIN")))
      .exchange()
      .expectStatus().isOk
      .expectHeader().contentType(MediaType.APPLICATION_JSON)
      .expectBody(HdcLicence::class.java)
      .returnResult().responseBody

    // Then
    assertThat(result).isNotNull
    assertThat(result?.status).isEqualTo(HdcStatus.ELIGIBILITY_CHECKS_COMPLETE)
    assertThat(result?.pauseReasonType).isNull()
  }

  private companion object {
    val prisonerSearchMockServer = PrisonerSearchMockServer()
    val prisonApiMockServer = PrisonApiMockServer()

    @JvmStatic
    @BeforeAll
    fun startMocks() {
      hmppsAuthMockServer.start()
      hmppsAuthMockServer.stubGrantToken()
      prisonerSearchMockServer.start()
      prisonApiMockServer.start()
    }

    @JvmStatic
    @AfterAll
    fun stopMocks() {
      hmppsAuthMockServer.stop()
      prisonerSearchMockServer.stop()
      prisonApiMockServer.stop()
    }

    private fun stubPrisoners(bookingId: Long) {
      prisonerSearchMockServer.stubSearchPrisonersByBookingIds(
        listOf(
          Prisoner(
            prisonerNumber = "A1234AA",
            bookingId = bookingId.toString(),
            prisonId = "MDI",
            lastPrisonId = "MDI",
            topupSupervisionExpiryDate = LocalDate.now(),
            licenceExpiryDate = LocalDate.now().minusDays(1),
            homeDetentionCurfewEligibilityDate = LocalDate.now().minusDays(2),
          ),
          Prisoner("A1234CC", "30", "MDI", "MDI", topupSupervisionExpiryDate = null, licenceExpiryDate = LocalDate.now(), homeDetentionCurfewEligibilityDate = LocalDate.now().minusDays(2)),
          Prisoner("A1234EE", "50", "MDI", "MDI", topupSupervisionExpiryDate = null, licenceExpiryDate = null, homeDetentionCurfewEligibilityDate = LocalDate.now().minusDays(2)),
        ),
      )
    }
  }
}
