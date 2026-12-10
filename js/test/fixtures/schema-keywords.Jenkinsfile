// For check.test.mjs: three schema mistakes, each on a line of its own and
// far below the start of the schema string. The one on the "note" line
// follows two Groovy escapes, which make the string shorter than its source.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      runtime: 'schema-form',
      schema: '''{
        "type": "object",
        "required": ["env"],
        "properties": {
          "env": { "enum": ["dev", "prod"] },
          "note": { "type": "string", "description": "A \\"quoted\\" word", "maxLen": 80 },
          "services": { "type": "array", "items": { "type": "strng" } }
        },
        "if": { "properties": { "env": { "const": "prod" } } }
      }''',
      defaultJson: '{"env":"dev"}')
  }
  stages { stage('Show') { steps { echo "${params.DEPLOY}" } } }
}
