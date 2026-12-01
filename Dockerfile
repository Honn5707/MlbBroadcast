# ---- 1) Build stage: Gradle wrapper로 bootJar 생성 ----
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /workspace

# 의존성 레이어 캐시: 빌드 스크립트만 먼저 복사해 의존성 다운로드
COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon > /dev/null

COPY src ./src
RUN ./gradlew bootJar -x test --no-daemon

# ---- 2) Runtime stage: JRE만 포함 ----
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system app && useradd --system --gid app app
COPY --from=builder /workspace/build/libs/*.jar /app/app.jar
USER app

EXPOSE 8080
# 프로필은 SPRING_PROFILES_ACTIVE(main | sim)로 지정
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
