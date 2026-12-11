$env:JAVA_HOME = "D:\java17"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
& "D:\apache-maven-3.6.3-bin\apache-maven-3.6.3\bin\mvn.cmd" -f "D:\projects\course-ai-agent\pom.xml" -s "D:\projects\course-ai-agent\settings-public.xml" test
