# ============================================================
# Этап 1: сборка jar. Maven ставится и работает ВНУТРИ контейнера,
# так что на хост-машине Maven не нужен — нужен только Docker.
# ============================================================
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# Сначала копируем только pom.xml и качаем зависимости — это отдельный
# слой Docker-кэша: если pom.xml не менялся, зависимости не перекачиваются
# заново при каждой пересборке после правки кода.
COPY pom.xml .
RUN mvn -B dependency:go-offline

# Теперь копируем исходники и собираем сам jar (тесты пропускаем, чтобы
# сборка образа не падала из-за отсутствия тестового окружения).
COPY src ./src
RUN mvn -B clean package -DskipTests

# ============================================================
# Этап 2: рантайм. Берём только JRE (не JDK) — образ значительно легче.
# ============================================================
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# Непривилегированный пользователь — не запускаем процесс от root.
RUN addgroup -S app && adduser -S app -G app

# Папки для персистентных данных: сюда будем монтировать volume'ы,
# чтобы база (H2) и загруженные аватарки не терялись при пересоздании контейнера.
RUN mkdir -p /app/data /app/uploads && chown -R app:app /app

COPY --from=build /build/target/*.jar /app/app.jar
RUN chown app:app /app/app.jar

USER app

EXPOSE 8080

# Простая проверка живости контейнера (страница отдаётся без авторизации).
HEALTHCHECK --interval=30s --timeout=3s --start-period=20s --retries=3 \
  CMD wget -q --spider http://localhost:8080/ || exit 1

# JAVA_OPTS можно переопределить при запуске (например -e JAVA_OPTS="-Xmx256m")
ENV JAVA_OPTS=""

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
