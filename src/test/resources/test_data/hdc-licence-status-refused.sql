UPDATE licences
SET licence = jsonb_set(
  licence,
  '{risk}',
  '{
    "riskManagement": {
      "version": "3",
      "hasConsideredChecks": "Yes",
      "awaitingOtherInformation": "Yes",
      "proposedAddressSuitable": "No",
      "manageInTheCommunity": "Yes",
      "pomConsultation": "Yes",
      "mentalHealthPlan": "No"
    }
  }'
)
WHERE booking_id = 43210;
