#!/bin/sh
set -eu
export DB_URL='jdbc:postgresql://postgresql:5432/stlab?currentSchema=lab'
export DB_USERNAME=stlab_migrator
export DB_PASSWORD="$(cat /run/secrets/stlab_migrator.password)"
export FLYWAY_INIT_SQL='SET ROLE stlab_owner'
test -n "$DB_PASSWORD"
case "${1:-}" in
  baseline)
    exec mvn -o -B -q -f /migration/pom.xml -Dlab.flyway.history-schema=lab_flyway \
      -Dflyway.baselineVersion=25 '-Dflyway.baselineDescription=Infrastructure rebuild' flyway:baseline
    ;;
  deploy)
    mvn -o -B -q -f /migration/pom.xml -Dlab.flyway.history-schema=lab_flyway \
      -Dflyway.ignoreMigrationPatterns=versioned:pending flyway:validate
    mvn -o -B -q -f /migration/pom.xml -Dlab.flyway.history-schema=lab_flyway flyway:migrate
    exec mvn -o -B -q -f /migration/pom.xml -Dlab.flyway.history-schema=lab_flyway \
      -Dflyway.ignoreMigrationPatterns= flyway:validate
    ;;
  *) echo 'Expected baseline or deploy' >&2; exit 2 ;;
esac
