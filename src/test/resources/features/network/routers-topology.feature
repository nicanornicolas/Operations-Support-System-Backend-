Feature: Router Topology
  Background:
    * configure headers = { Authorization: '#("Bearer " + authToken)' }

  Scenario: Get network router topology
    Given url baseUrl
    And path '/api/v1/network/routers/topology'
    When method GET
    Then status 200
    And match response.status == 200
    And match response.success == true
