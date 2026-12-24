@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
call build.bat
if errorlevel 1 exit /b 1
for %%T in (
    com.oceanfish.SelfTest
    com.oceanfish.data.DataStoreTest
    com.fishscience.repository.FishFileRepositoryTest
    com.fishscience.adapter.FishAdapterTest
    com.fishscience.persistence.FileStateRepositoryTest
    com.fishscience.auth.AuthServiceTest
    com.fishscience.exchange.ExchangeTest
    com.fishscience.service.SharedFishServiceTest
    com.fishscience.protocol.NetworkProtocolTest
    com.fishscience.client.BackendClientTest
    com.fishscience.server.ServerResourceTest
    com.fishscience.server.PhotoStorageTest
    com.fishscience.server.BackendNetworkTest
    com.fishscience.client.CollaborationClientTest
    com.fishscience.server.BroadcastResourceTest
    com.fishscience.server.CollaborationTest
    com.fishscience.integration.SwingCollaborationAdapterTest
) do (
    echo Running %%T
    java -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp out %%T
    if errorlevel 1 exit /b 1
)
echo All test suites passed.
exit /b 0