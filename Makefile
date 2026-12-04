.PHONY: up up-prod down down-prod down-v-prod logs build-no-cache rebuild all \
        character-manager recapmanager storycontent-manager \
        texttospeechmanager scenes accountmanager

# Docker
up:
	docker compose up -d

up-prod:
	docker compose --profile prod up -d

down:
	docker compose down

down-prod:
	docker compose --profile prod down

down-v:
	docker compose down -v

down-v-prod:
	docker compose --profile prod down -v

logs:
	docker compose logs -f

logs-prod:
	docker compose --profile prod logs -f

build-no-cache:
	docker compose --profile prod build --no-cache

rebuild: build-no-cache
	docker compose --profile prod up -d


# Maven
SERVICES := \
	microservices/character-manager-service/pom.xml \
	microservices/recapManager/pom.xml \
	microservices/storycontent-manager/pom.xml \
	microservices/textToSpeechManager/pom.xml \
	microservices/Scenes/scene-indexer/pom.xml \
	microservices/Scenes/scene-manager/pom.xml \
	microservices/accountManager/pom.xml

# Individual services
character-manager:
	mvn -f microservices/character-manager-service/pom.xml clean package -U
	docker compose --profile prod build --no-cache character-manager

recapmanager:
	mvn -f microservices/recapManager/pom.xml clean package -U
	docker compose --profile prod build --no-cache recap-manager

storycontent-manager:
	mvn -f microservices/storycontent-manager/pom.xml clean package -U
	docker compose --profile prod build --no-cache storycontent-manager

texttospeechmanager:
	mvn -f microservices/textToSpeechManager/pom.xml clean package -U
# wait for container name
# docker compose --profile prod build --no-cache

accountmanager:
	mvn -f microservices/accountManager/pom.xml clean package -U
# wait for container name
#	docker compose --profile prod build --no-cache

.PHONY: monitoring-up monitoring-down monitoring-logs

monitoring-up:
	docker compose -f monitoring/monitoring-compose.yml up -d

monitoring-down:
	docker compose -f monitoring/monitoring-compose.yml down

monitoring-logs:
	docker compose -f monitoring/monitoring-compose.yml logs -f

# Both scene services
scenes:
	mvn -f microservices/Scenes/scene-indexer/pom.xml clean package -U
	mvn -f microservices/Scenes/scene-manager/pom.xml clean package -U

# Build everything
all:
	@for pom in $(SERVICES); do \
		echo "Building $$pom..."; \
		mvn -f $$pom clean package -U || exit 1; \
	done