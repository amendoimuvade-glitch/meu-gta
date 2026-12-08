#!/bin/sh
# Gradle wrapper launcher (padrão). Precisa de gradle/wrapper/gradle-wrapper.jar
# e de JAVA_HOME apontando para JDK 17. Se não tiver o jar, baixe em:
# https://github.com/gradle/gradle/raw/v8.7.0/gradle/wrapper/gradle-wrapper.jar
APP_NAME="Gradle"
APP_BASE_NAME=$(basename "$0")
GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
WRAPPER_JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
if [ -z "$JAVA_HOME" ]; then
  JAVA_EXE=$(command -v java)
else
  JAVA_EXE="$JAVA_HOME/bin/java"
fi
if [ ! -x "$JAVA_EXE" ]; then
  echo "ERRO: java não encontrado. Instale o JDK 17 e defina JAVA_HOME." >&2
  exit 1
fi
if [ ! -f "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" ]; then
  echo "ERRO: gradle-wrapper.jar não encontrado em gradle/wrapper/." >&2
  echo "Baixe: https://github.com/gradle/gradle/raw/v8.7.0/gradle/wrapper/gradle-wrapper.jar" >&2
  exit 1
fi
exec "$JAVA_EXE" -classpath "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
