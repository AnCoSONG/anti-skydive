Pod::Spec.new do |s|
  s.name             = 'AntiSkydive'
  s.version          = '0.1.0'
  s.summary          = 'Detect superhuman, agent-speed UI operations and raise one global SkydiveDetectedError.'
  s.description      = <<-DESC
    anti-skydive detects computer-use agents driving your app at superhuman speed (taps, keys,
    navigation, pointer teleports) and raises a single, well-typed SkydiveDetectedError that your
    team handles centrally. Same contract, error JSON and detectors as the Web and Android SDKs.
  DESC
  s.homepage         = 'https://ancosong.github.io/anti-skydive/platforms/ios'
  s.license          = { :type => 'MIT' }
  s.author           = 'anti-skydive contributors'
  s.source           = { :git => 'https://github.com/AnCoSONG/anti-skydive.git', :tag => "ios-v#{s.version}" }

  s.ios.deployment_target = '14.0'
  s.swift_versions        = ['5.9', '5.10', '6.0']
  s.frameworks            = 'Foundation', 'UIKit', 'SwiftUI', 'Combine'

  # Paths are relative to the repository root (the pod's source root when fetched from git/trunk).
  # Both SPM targets compile into one `AntiSkydive` module here.
  s.source_files = 'packages/ios/Sources/AntiSkydiveCore/**/*.swift', 'packages/ios/Sources/AntiSkydive/**/*.swift'
end
