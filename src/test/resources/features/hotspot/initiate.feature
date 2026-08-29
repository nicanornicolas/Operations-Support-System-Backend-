Feature: Hotspot Initiate
  Background:
    * configure headers = { Authorization: '#("Bearer " + authToken)' }

  Scenario: Initiate hotspot session (STK push)
    Given url baseUrl
    And path '/api/v1/hotspot/initiate'
    And request { phone: '254712345678', packageId: 1 }
    When method POST
    Then status 201
    And match response.status == 201
    And match response.success == true
