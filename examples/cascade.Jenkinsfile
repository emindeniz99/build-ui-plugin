// Dependent options with no form code. "oneOf" lists the choices with their
// labels, and "x-show-if" on a choice says for which environment it is there.
// The controller reads the same list, so it refuses a cluster of another
// environment, and a production deploy without a ticket, on every path that
// starts a build. docs/cookbook.md explains it.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'TARGET',
      description: 'Where to deploy',
      schema: '''{
        "type": "object",
        "required": ["environment", "cluster", "ticket"],
        "additionalProperties": false,
        "properties": {
          "environment": {"title": "Environment", "oneOf": [
            {"const": "dev", "title": "Development"},
            {"const": "staging", "title": "Staging"},
            {"const": "production", "title": "Production"}
          ]},
          "cluster": {"title": "Cluster", "oneOf": [
            {"const": "dev-1", "title": "Shared development cluster", "x-show-if": {"environment": "dev"}},
            {"const": "staging-eu", "title": "Europe", "x-show-if": {"environment": "staging"}},
            {"const": "staging-us", "title": "United States", "x-show-if": {"environment": "staging"}},
            {"const": "prod-eu-1", "title": "Europe (Dublin)", "x-show-if": {"environment": "production"}},
            {"const": "prod-eu-2", "title": "Europe (Frankfurt)", "x-show-if": {"environment": "production"}},
            {"const": "prod-us-1", "title": "United States (Virginia)", "x-show-if": {"environment": "production"}}
          ]},
          "ticket": {"type": "string", "title": "Change ticket", "description": "For example OPS-1234",
            "pattern": "^OPS-[0-9]{1,6}$", "x-show-if": {"environment": "production"}}
        }
      }''',
      defaultJson: '{"environment": "dev", "cluster": "dev-1"}')
  }
  stages {
    stage('Deploy') {
      steps {
        script {
          def target = readUiParameter('TARGET')
          echo "Deploying to cluster ${target.cluster} in ${target.environment}"
        }
      }
    }
  }
}
