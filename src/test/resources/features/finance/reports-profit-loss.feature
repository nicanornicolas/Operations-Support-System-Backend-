Feature: Profit Loss Report
  Background:
    * configure headers = { Authorization: '#("Bearer " + authToken)' }

  Scenario: Get profit and loss report
    Given url baseUrl
    And path '/api/v1/finance/reports/profit-loss'
    When method GET
    Then status 200
    And match response.status == 200
    And match response.success == true
