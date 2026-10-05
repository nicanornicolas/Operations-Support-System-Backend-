Feature: Active Packages (Admin)
  Background:
    * configure headers = { Authorization: '#("Bearer " + authToken)' }

  Scenario: Get active packages with authentication
    Given url baseUrl
    And path '/api/v1/system/packages/active'
    When method GET
    Then status 200
    And match response.status == 200
    And match response.success == true
    And match response.data == '#array'
