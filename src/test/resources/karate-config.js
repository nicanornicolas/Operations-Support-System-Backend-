function fn() {
  var env = karate.env || 'dev';
  var baseUrl = karate.properties['baseUrl'] || 'http://localhost:8381';
  var config = {
    env: env,
    baseUrl: baseUrl
  };
  return config;
}
