FROM apache/spark:3.5.8 AS spark
FROM eclipse-temurin:17-jre-jammy
COPY --from=spark /opt/spark /opt/spark
ENV SPARK_HOME=/opt/spark
WORKDIR /opt/spark
COPY submit.sh /opt/musicbrainz/submit.sh
ENTRYPOINT ["/bin/bash", "/opt/musicbrainz/submit.sh"]
