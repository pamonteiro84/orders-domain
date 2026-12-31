.PHONY: docker db-up db-down db-reset build lint format fix test test-orders test-payments test-assistant ci run run-orders run-payments run-assistant up stop clean clean-all

-include .env
export

docker:
	@docker info >/dev/null 2>&1 || orb start

db-up: docker
	docker compose --profile app stop orders-service payments-service assistant-service
	docker compose up -d --wait

db-down: docker
	docker compose --profile app down

db-reset: docker
	docker compose --profile app down -v

build:
	./gradlew assemble

lint:
	./gradlew spotlessCheck checkstyleMain checkstyleTest

format:
	./gradlew spotlessApply

fix:
	./gradlew spotlessApply checkstyleMain checkstyleTest
	@git status --short

test: docker
	./gradlew cleanTest test

test-orders: docker
	./gradlew :orders-service:cleanTest :orders-service:test

test-payments: docker
	./gradlew :payments-service:cleanTest :payments-service:test

test-assistant: docker
	./gradlew :assistant-service:cleanTest :assistant-service:test

ci: build lint test

run-orders: db-up
	./gradlew :orders-service:bootRun --no-daemon

run-payments: db-up
	./gradlew :payments-service:bootRun --no-daemon

run-assistant: db-up
	./gradlew :assistant-service:bootRun --no-daemon

run: db-up
	$(MAKE) -j3 run-orders run-payments run-assistant

up: docker stop
	docker compose --profile app up -d --build --wait

stop:
	@for port in 8080 8081 8082; do \
		pid=$$(lsof -a -c java -tiTCP:$$port -sTCP:LISTEN); \
		if [ -n "$$pid" ]; then kill $$pid && echo "stopped $$port ($$pid)"; else echo "nothing on $$port"; fi; \
	done

clean:
	./gradlew clean
	./gradlew --stop
	rm -rf .gradle

clean-all: clean
	rm -rf $(HOME)/.gradle/caches
	docker system prune
