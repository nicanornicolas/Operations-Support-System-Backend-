Feature: Public Hotspot Packages
  Scenario: Get active packages without authentication
    Given url baseUrl
    And path '/api/v1/hotspot/packages'
    When method GET
    Then status 200
    And match response.status == 200
    And match response.success == true
    And match response.data == '#array'
    And match response.timestamp == '#notnull'
