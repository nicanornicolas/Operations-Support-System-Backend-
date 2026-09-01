Feature: User Login
  Background:
    * url baseUrl

  Scenario: Authenticate and get JWT token
    Given path '/api/v1/auth/login'
    And request { username: 'admin', password: 'admin123' }
    When method POST
    Then status 200
    And match response.token == '#notnull'
    * def authToken = response.token
    * configure headers = { Authorization: '#("Bearer " + authToken)' }
